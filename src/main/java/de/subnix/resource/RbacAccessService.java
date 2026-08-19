package de.subnix.resource;

import io.fabric8.kubernetes.api.model.APIResource;
import io.fabric8.kubernetes.api.model.authorization.v1.ResourceAttributes;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReviewSpec;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native replacement for `kubectl auth can-i --list --as=...` -- kubectl
 * itself has no `-o json` for this, so the predecessor passed the raw
 * text table straight through unparsed. Here the same underlying
 * mechanism kubectl uses (API discovery + a SubjectAccessReview per
 * resource/verb combination) is rebuilt directly against the fabric8
 * client -- a genuine improvement over the original design: a real,
 * structured, sortable/filterable result instead of a read-only raw-text
 * passthrough.
 *
 * <p>The K8s API has no bulk SubjectAccessReview endpoint -- "bundled"
 * here means client-side parallelization over a bounded thread pool, not
 * a single server call, mirroring what kubectl's own `--list`
 * implementation does internally (many concurrent requests, not one
 * long serial chain).
 */
@ApplicationScoped
public class RbacAccessService
{
    private static final List<String> CANDIDATE_VERBS = List.of("get", "list", "watch", "create", "update", "patch",
        "delete", "deletecollection");

    /**
     * fabric8's discovery API only puts {@code groupVersion} on the LIST
     * ({@code APIResourceList.getGroupVersion()}, e.g. "apps/v1") --
     * verified live against the real cluster's raw discovery JSON,
     * individual {@code APIResource} entries have NO group/version
     * fields of their own at all. This pairs each discovered resource
     * with the group/version of the list it came from.
     */
    private record DiscoveredResource(APIResource resource, String group, String version)
    {
    }

    @Inject
    KubernetesClientProvider provider;

    public List<AccessEntry> effectiveAccess(String context, String namespace, String serviceAccountName)
    {
        KubernetesClient client = provider.forContext(context);
        String user = "system:serviceaccount:" + namespace + ":" + serviceAccountName;

        List<DiscoveredResource> resources = discoverResources(client);

        ExecutorService executor = Executors.newFixedThreadPool(20);
        try
        {
            List<CompletableFuture<AccessEntry>> futures = resources.stream()
                .map(r -> CompletableFuture.supplyAsync(() -> checkResource(client, user, namespace, r), executor))
                .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
        finally
        {
            executor.shutdown();
        }
    }

    private AccessEntry checkResource(KubernetesClient client, String user, String namespace,
        DiscoveredResource discovered)
    {
        APIResource resource = discovered.resource();
        boolean namespaced = Boolean.TRUE.equals(resource.getNamespaced());
        List<String> verbsToCheck = resource.getVerbs() == null
            ? CANDIDATE_VERBS
            : CANDIDATE_VERBS.stream().filter(resource.getVerbs()::contains).toList();

        Set<String> allowed = new LinkedHashSet<>();
        for (String verb : verbsToCheck)
        {
            if (isAllowed(client, user, namespace, namespaced, discovered, verb))
            {
                allowed.add(verb);
            }
        }
        return new AccessEntry(resource.getName(), namespaced, allowed);
    }

    private boolean isAllowed(KubernetesClient client, String user, String namespace, boolean namespaced,
        DiscoveredResource discovered, String verb)
    {
        try
        {
            APIResource resource = discovered.resource();
            ResourceAttributes attrs = new ResourceAttributes();
            attrs.setGroup(discovered.group());
            attrs.setVersion(discovered.version());
            attrs.setResource(baseResourceName(resource));
            if (resource.getName().contains("/"))
            {
                attrs.setSubresource(resource.getName().substring(resource.getName().indexOf('/') + 1));
            }
            attrs.setVerb(verb);
            if (namespaced)
            {
                attrs.setNamespace(namespace);
            }

            SubjectAccessReviewSpec spec = new SubjectAccessReviewSpec();
            spec.setUser(user);
            spec.setResourceAttributes(attrs);

            SubjectAccessReview sar = new SubjectAccessReview();
            sar.setSpec(spec);

            SubjectAccessReview result = client.authorization().v1().subjectAccessReview().create(sar);
            return Boolean.TRUE.equals(result.getStatus() == null ? null : result.getStatus().getAllowed());
        }
        catch (KubernetesClientException e)
        {
            return false;
        }
    }

    private static String baseResourceName(APIResource resource)
    {
        String name = resource.getName();
        int slash = name.indexOf('/');
        return slash < 0 ? name : name.substring(0, slash);
    }

    /**
     * Discovers every resource type the cluster exposes (core v1 + every
     * named API group's preferred version), including CRDs and
     * subresources -- deliberately NOT the same hardcoded 21-kind table
     * ResourceKind uses (see PLAN.md's Architektur-Entscheidungen: this
     * is the one place a full, live discovery genuinely matters, since
     * `kubectl auth can-i --list` covers the whole API surface too, not
     * just this app's curated resource list).
     */
    private static List<DiscoveredResource> discoverResources(KubernetesClient client)
    {
        List<DiscoveredResource> resources = new ArrayList<>();
        try
        {
            var core = client.getApiResources("v1");
            if (core != null && core.getResources() != null)
            {
                for (var r : core.getResources())
                {
                    resources.add(new DiscoveredResource(r, "", "v1"));
                }
            }
        }
        catch (KubernetesClientException ignored)
        {
        }

        var groups = client.getApiGroups();
        if (groups != null && groups.getGroups() != null)
        {
            for (var group : groups.getGroups())
            {
                if (group.getPreferredVersion() == null)
                {
                    continue;
                }
                String groupVersion = group.getPreferredVersion().getGroupVersion();
                try
                {
                    var list = client.getApiResources(groupVersion);
                    if (list != null && list.getResources() != null)
                    {
                        String g = group.getName();
                        String v = groupVersion.contains("/")
                            ? groupVersion.substring(groupVersion.indexOf('/') + 1)
                            : groupVersion;
                        for (var r : list.getResources())
                        {
                            resources.add(new DiscoveredResource(r, g, v));
                        }
                    }
                }
                catch (KubernetesClientException ignored)
                {
                    // One group's discovery failing (e.g. a broken aggregated API service) must not
                    // break the whole access table.
                }
            }
        }
        return resources;
    }
}
