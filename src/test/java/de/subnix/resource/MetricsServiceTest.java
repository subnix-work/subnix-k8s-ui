package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

/** Cross-checked against real `kubectl top nodes`/`kubectl top pods` output on the local k3s cluster. */
@QuarkusTest
class MetricsServiceTest
{
    @Inject
    MetricsService metrics;

    @Test
    void nodeMetricsMatchRealClusterData()
    {
        var all = metrics.nodeMetrics(null);
        assertEquals(1, all.size());
        var node = all.get(0);
        assertEquals("archlinux", node.name());
        // Cross-checked against `kubectl top nodes` at the time of writing: ~106m / ~12209Mi.
        // Live cluster load fluctuates, so only sanity-checked as plausible ranges, not exact.
        assertTrue(node.cpuMillicores() > 0 && node.cpuMillicores() < 10_000,
            "implausible CPU value: " + node.cpuMillicores());
        assertTrue(node.memoryBytes() > 1_000_000_000L, "implausible memory value: " + node.memoryBytes());

        var single = metrics.nodeMetrics(null, "archlinux");
        assertEquals("archlinux", single.name());
    }

    @Test
    void podMetricsReturnRealContainerBreakdown()
    {
        var all = metrics.podMetrics(null);
        assertFalse(all.isEmpty(), "expected metrics for at least one real pod");
        assertTrue(all.stream().anyMatch(m -> "coredns-76c974cb66-24j6j".equals(m.pod())),
            "expected coredns among the metered pods: " + all.stream().map(PodMetricInfo::pod).toList());

        var subnix = metrics.podMetrics(null, "subnix");
        subnix.forEach(m -> assertEquals("subnix", m.namespace()));
    }
}
