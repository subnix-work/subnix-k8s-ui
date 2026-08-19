package de.subnix.resource;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClientException;
import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Node cordon/uncordon/drain -- fabric8's kubernetes-client-api:7.8.0 has
 * no built-in Drainable/.drain() convenience (verified: no such
 * interface exists in the jars), so drain is built manually from the
 * same primitives `kubectl drain --ignore-daemonsets
 * --delete-emptydir-data` itself uses: a field-selector pod listing, a
 * DaemonSet-ownership filter, and per-pod PodResource.evict() (which
 * itself already respects PodDisruptionBudgets server-side, returning
 * 429 on conflict -- same as kubectl drain's own retry loop).
 */
@ApplicationScoped
public class NodeOperationsService
{
    private static final Duration DRAIN_BUDGET = Duration.ofSeconds(120);
    private static final Set<String> TERMINAL_PHASES = Set.of("Succeeded", "Failed");

    @Inject
    KubernetesClientProvider provider;

    public void cordon(String context, String name)
    {
        setUnschedulable(context, name, true);
    }

    public void uncordon(String context, String name)
    {
        setUnschedulable(context, name, false);
    }

    private void setUnschedulable(String context, String name, boolean unschedulable)
    {
        try
        {
            var resource = provider.forContext(context).nodes().withName(name);
            RetryOnConflict.run(() -> resource.edit(n -> {
                n.getSpec().setUnschedulable(unschedulable);
                return n;
            }));
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    /**
     * Cordons the node, then evicts every non-DaemonSet, non-terminal pod
     * on it, retrying 429 ("would violate the pod's disruption budget")
     * with backoff until the shared {@link #DRAIN_BUDGET} runs out.
     * Throws with a precise account of what did/didn't get evicted rather
     * than silently returning after a partial drain.
     */
    public void drain(String context, String name)
    {
        cordon(context, name);

        var client = provider.forContext(context);
        List<Pod> candidates = drainCandidates(context, name);

        Instant deadline = Instant.now().plus(DRAIN_BUDGET);
        List<String> failed = new ArrayList<>();
        for (Pod pod : candidates)
        {
            String podRef = pod.getMetadata().getNamespace() + "/" + pod.getMetadata().getName();
            if (!evictWithRetry(client, pod, deadline))
            {
                failed.add(podRef);
            }
        }

        if (!failed.isEmpty())
        {
            throw new K8sUiException(504, "Drain of node \"" + name + "\" timed out after " + DRAIN_BUDGET.toSeconds()
                + "s with " + failed.size() + " of " + candidates.size() + " pod(s) not evicted: " + failed);
        }
    }

    /**
     * The `--ignore-daemonsets` pod selection step, split out from
     * {@link #drain} so it can be exercised in isolation (read-only,
     * no eviction) against a real, shared cluster where actually
     * draining the only node would be destructive.
     */
    List<Pod> drainCandidates(String context, String nodeName)
    {
        try
        {
            return provider.forContext(context).pods().inAnyNamespace()
                .withField("spec.nodeName", nodeName)
                .list().getItems().stream()
                .filter(pod -> !TERMINAL_PHASES.contains(pod.getStatus() == null ? "" : pod.getStatus().getPhase()))
                .filter(pod -> pod.getMetadata().getOwnerReferences().stream()
                    .noneMatch(ref -> "DaemonSet".equals(ref.getKind())))
                .toList();
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    private boolean evictWithRetry(io.fabric8.kubernetes.client.KubernetesClient client, Pod pod, Instant deadline)
    {
        long backoffMs = 2000;
        while (Instant.now().isBefore(deadline))
        {
            try
            {
                if (client.pods().inNamespace(pod.getMetadata().getNamespace())
                    .withName(pod.getMetadata().getName()).evict())
                {
                    return true;
                }
            }
            catch (KubernetesClientException e)
            {
                if (e.getCode() != 429)
                {
                    throw K8sUiException.from(e);
                }
                // PDB conflict -- kubectl drain retries these too, not a hard failure.
            }
            try
            {
                long remainingMs = Duration.between(Instant.now(), deadline).toMillis();
                if (remainingMs <= 0)
                {
                    break;
                }
                Thread.sleep(Math.min(backoffMs, remainingMs));
            }
            catch (InterruptedException ie)
            {
                Thread.currentThread().interrupt();
                return false;
            }
            backoffMs = Math.min(backoffMs * 2, 8000);
        }
        return false;
    }
}
