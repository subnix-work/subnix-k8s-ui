package de.subnix.resource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generic, kind-string-driven Kubernetes resource access -- ONE code path
 * for all 21 kinds in {@link ResourceKind#ALL} via fabric8's
 * genericKubernetesResources(ResourceDefinitionContext), not a typed
 * accessor per kind. Mirrors the predecessor's own generic
 * `kubectl get {kind}` design principle: a 22nd kind (or a CRD) is a new
 * ResourceKind table entry, not a new Java method.
 *
 * <p><b>Context is an explicit parameter, not read from an injected
 * ContextFilter.</b> An earlier version of this class injected the
 * session-scoped ContextFilter directly and read it lazily inside each
 * method -- that breaks with a real ContextNotActiveException as soon as
 * the method runs without an active Vaadin session CDI context, which
 * happens in @QuarkusTest (confirmed live) and, more importantly, is
 * exactly what the planned pollAsync background-executor offload (see
 * PLAN.md, "Nicht-blockierende UI-Anbindung") does on purpose to keep
 * blocking Kubernetes calls off the Vaadin session/event-loop thread.
 * Callers must read ContextFilter.getContext() themselves on the UI
 * thread and pass the resulting string in, before any work is handed off
 * to a background thread.
 */
@ApplicationScoped
public class ResourceService
{
    @Inject
    KubernetesClientProvider provider;

    private final ObjectMapper mapper = new ObjectMapper();
    private final KubernetesSerialization serialization = new KubernetesSerialization();

    private MixedOperation<GenericKubernetesResource, io.fabric8.kubernetes.api.model.GenericKubernetesResourceList,
        io.fabric8.kubernetes.client.dsl.Resource<GenericKubernetesResource>> operation(String context,
        ResourceKind kind)
    {
        return provider.forContext(context).genericKubernetesResources(kind.toResourceDefinitionContext());
    }

    /** All instances of {@code kind} across every namespace (or all, for a cluster-scoped kind). */
    public JsonNode list(String context, String kind)
    {
        return list(context, kind, null);
    }

    /** Instances of {@code kind} in {@code namespace}, or all namespaces if {@code namespace} is null/blank. */
    public JsonNode list(String context, String kind, String namespace)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            List<GenericKubernetesResource> items = (rk.namespaced() && namespace != null && !namespace.isBlank())
                ? op.inNamespace(namespace).list().getItems()
                : (rk.namespaced() ? op.inAnyNamespace().list().getItems() : op.list().getItems());
            return wrapAsList(items);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    public JsonNode get(String context, String kind, String namespace, String name)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            GenericKubernetesResource resource = rk.namespaced()
                ? op.inNamespace(namespace).withName(name).get()
                : op.withName(name).get();
            if (resource == null)
            {
                throw new K8sUiException(404, kind + " \"" + name + "\" not found");
            }
            return toJson(resource);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    public void delete(String context, String kind, String namespace, String name)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            var resource = rk.namespaced() ? op.inNamespace(namespace).withName(name) : op.withName(name);
            resource.delete();
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    /** Only works for kinds with a `/scale` subresource (Deployments/StatefulSets/ReplicaSets) -- the API server itself rejects anything else with a clear error, exactly like `kubectl scale` does. */
    public void scale(String context, String kind, String namespace, String name, int replicas)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            var resource = rk.namespaced() ? op.inNamespace(namespace).withName(name) : op.withName(name);
            resource.scale(replicas);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    /**
     * `kubectl rollout restart`'s equivalent: a merge-patch on
     * spec.template.metadata.annotations["kubectl.kubernetes.io/
     * restartedAt"], the exact mechanism `kubectl rollout restart` itself
     * uses. Deliberately implemented as one uniform patch instead of the
     * typed `TimeoutImageEditReplacePatchable.restart()` convenience
     * method -- that one only exists on `RollableScalableResource`
     * (Deployment/StatefulSet/ReplicaSet), NOT on DaemonSet, and this
     * needs to cover all three restartable kinds through the same
     * generic code path (see ResourceKind.RESTARTABLE).
     */
    @SuppressWarnings("unchecked")
    public void restart(String context, String kind, String namespace, String name)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            var resource = rk.namespaced() ? op.inNamespace(namespace).withName(name) : op.withName(name);
            RetryOnConflict.run(() -> resource.edit(r -> {
                Map<String, Object> spec = (Map<String, Object>) r.getAdditionalProperties()
                    .computeIfAbsent("spec", k -> new LinkedHashMap<String, Object>());
                Map<String, Object> template = (Map<String, Object>) spec
                    .computeIfAbsent("template", k -> new LinkedHashMap<String, Object>());
                Map<String, Object> metadata = (Map<String, Object>) template
                    .computeIfAbsent("metadata", k -> new LinkedHashMap<String, Object>());
                Map<String, Object> annotations = (Map<String, Object>) metadata
                    .computeIfAbsent("annotations", k -> new LinkedHashMap<String, Object>());
                annotations.put("kubectl.kubernetes.io/restartedAt", java.time.Instant.now().toString());
                return r;
            }));
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    public String getYaml(String context, String kind, String namespace, String name)
    {
        ResourceKind rk = ResourceKind.byKind(kind);
        try
        {
            var op = operation(context, rk);
            GenericKubernetesResource resource = rk.namespaced()
                ? op.inNamespace(namespace).withName(name).get()
                : op.withName(name).get();
            if (resource == null)
            {
                throw new K8sUiException(404, kind + " \"" + name + "\" not found");
            }
            return serialization.asYaml(resource);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    /**
     * `kubectl apply -f -`'s equivalent: Server-Side Apply (a genuine K8s
     * field-owner-based 3-way merge, not a client-computed patch) via
     * fabric8's {@code ServerSideApplicable.serverSideApply()}.
     *
     * <p>Uses {@code forceConflicts()} -- found live that a plain SSA call
     * is rejected with 409 "Apply failed with 1 conflict" as soon as the
     * object was last written by a different field manager (e.g. anything
     * created via `kubectl create`/`kubectl apply`/Helm, i.e. almost every
     * real object this UI will ever edit). The predecessor's actual
     * backend behavior (`kubectl apply -f -`, client-side apply) never had
     * this problem -- SSA is a deliberate upgrade (see PLAN.md's Phase 5
     * design note), but only if edits from this UI always win, matching
     * what a human clicking "Apply" after editing YAML here obviously
     * intends. Without forceConflicts(), Server-Side Apply would fail on
     * the very first edit of almost any pre-existing object.
     */
    public void applyYaml(String context, String namespace, String yaml)
    {
        try
        {
            var resource = provider.forContext(context).resource(yaml);
            // The API server rejects a Server-Side-Apply request whose body still
            // carries metadata.managedFields ("metadata.managedFields must be nil")
            // -- found live. kubectl strips this transparently before `apply`;
            // getYaml() above deliberately does NOT (it's informationally useful
            // in a raw "view YAML" tab), so it has to be stripped here instead,
            // right before the actual apply call.
            resource.item().getMetadata().setManagedFields(null);
            io.fabric8.kubernetes.client.dsl.Resource<io.fabric8.kubernetes.api.model.HasMetadata> scoped =
                (namespace != null && !namespace.isBlank()) ? resource.inNamespace(namespace) : resource;
            scoped.forceConflicts().serverSideApply();
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    private JsonNode toJson(GenericKubernetesResource resource)
    {
        try
        {
            return mapper.readTree(serialization.asJson(resource));
        }
        catch (JsonProcessingException e)
        {
            throw new K8sUiException(500, "Failed to parse serialized resource", e);
        }
    }

    private JsonNode wrapAsList(List<GenericKubernetesResource> items)
    {
        ObjectNode root = mapper.createObjectNode();
        ArrayNode array = root.putArray("items");
        for (GenericKubernetesResource item : items)
        {
            array.add(toJson(item));
        }
        return root;
    }
}
