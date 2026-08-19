package de.subnix.resource;

import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.client.KubernetesClientException;
import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.List;

/**
 * CPU/Memory usage via fabric8's built-in {@code client.top()} DSL
 * (metrics.k8s.io, requires metrics-server) -- no text-parsing of
 * `kubectl top --no-headers` the way the predecessor needed (`-o json`
 * doesn't exist for `kubectl top`, but the metrics API itself is
 * perfectly structured; fabric8 exposes it directly). Quantity's own
 * Ki/Mi/Gi/Ti/nano-suffix parsing replaces the predecessor's
 * hand-written parseMillicores/parseBytesQuantity.
 *
 * <p>Any failure talking to metrics.k8s.io (most commonly: no
 * metrics-server installed) is treated as the single, defined
 * "unavailable" case -- an empty list -- without pattern-matching a
 * specific error message/status code, same reasoning the predecessor
 * used for its own 503 path (not stable across metrics-server/API
 * versions).
 */
@ApplicationScoped
public class MetricsService
{
    @Inject
    KubernetesClientProvider provider;

    public List<NodeMetricInfo> nodeMetrics(String context)
    {
        try
        {
            return provider.forContext(context).top().nodes().metrics().getItems().stream()
                .map(m -> new NodeMetricInfo(m.getMetadata().getName(), cpuMillicores(m.getUsage()),
                    memoryBytes(m.getUsage())))
                .toList();
        }
        catch (KubernetesClientException e)
        {
            return List.of();
        }
    }

    public NodeMetricInfo nodeMetrics(String context, String name)
    {
        try
        {
            var m = provider.forContext(context).top().nodes().metrics(name);
            return new NodeMetricInfo(m.getMetadata().getName(), cpuMillicores(m.getUsage()), memoryBytes(m.getUsage()));
        }
        catch (KubernetesClientException e)
        {
            return null;
        }
    }

    public List<PodMetricInfo> podMetrics(String context)
    {
        return podMetrics(context, null);
    }

    public List<PodMetricInfo> podMetrics(String context, String namespace)
    {
        try
        {
            var client = provider.forContext(context);
            // PodMetricOperation has no inAnyNamespace() -- omitting .inNamespace(...) entirely already
            // means "all namespaces" here, matching `kubectl top pods -A`.
            var items = (namespace == null || namespace.isBlank())
                ? client.top().pods().metrics().getItems()
                : client.top().pods().metrics(namespace).getItems();
            return items.stream()
                .flatMap(pm -> pm.getContainers().stream().map(c -> new PodMetricInfo(pm.getMetadata().getNamespace(),
                    pm.getMetadata().getName(), c.getName(), cpuMillicores(c.getUsage()), memoryBytes(c.getUsage()))))
                .toList();
        }
        catch (KubernetesClientException e)
        {
            return List.of();
        }
    }

    public List<PodMetricInfo> podMetrics(String context, String namespace, String name)
    {
        try
        {
            var pm = provider.forContext(context).top().pods().metrics(namespace, name);
            return pm.getContainers().stream()
                .map(c -> new PodMetricInfo(namespace, name, c.getName(), cpuMillicores(c.getUsage()),
                    memoryBytes(c.getUsage())))
                .toList();
        }
        catch (KubernetesClientException e)
        {
            return List.of();
        }
    }

    private static long cpuMillicores(java.util.Map<String, Quantity> usage)
    {
        Quantity cpu = usage.get("cpu");
        if (cpu == null)
        {
            return 0;
        }
        return cpu.getNumericalAmount().multiply(BigDecimal.valueOf(1000)).longValue();
    }

    private static long memoryBytes(java.util.Map<String, Quantity> usage)
    {
        Quantity memory = usage.get("memory");
        if (memory == null)
        {
            return 0;
        }
        return Quantity.getAmountInBytes(memory).longValue();
    }
}
