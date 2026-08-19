package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

/**
 * Cordon/uncordon exercised for real (safe, reversible) against the
 * single real node "archlinux". Drain is exercised only up to candidate
 * selection (--ignore-daemonsets pod filtering) -- see NodeOperationsService
 * .drainCandidates's Javadoc -- an actual drain()/evict() would be
 * genuinely destructive against this shared, single-node cluster (it
 * would evict every real workload, including the subnix-rollout
 * deployment this cluster also runs), matching the predecessor's own
 * documented reasoning for not live-draining its own single-node test
 * cluster either.
 *
 * <p>Structural checks only (no DaemonSet pod, no terminal-phase pod
 * among the candidates), not an exact candidate count -- found live in
 * Phase 8: as more phases' tests create/delete their own throwaway pod
 * fixtures on this same shared single-node cluster, the total live pod
 * count (and therefore the exact candidate count) keeps shifting between
 * runs depending on test execution order/timing, exactly like Phase 6's
 * hardcoded kubectl cross-check counts already had to be loosened for
 * pods/events. An exact-count assertion here would be inherently flaky
 * for the same reason, not a real regression signal.
 */
@QuarkusTest
class NodeOperationsServiceTest
{
    private static final String NODE = "archlinux";

    @Inject
    NodeOperationsService nodeOps;

    @Inject
    ResourceService resources;

    @Test
    void cordonThenUncordonRoundTrips()
    {
        nodeOps.cordon(null, NODE);
        assertTrue(resources.get(null, "nodes", null, NODE).path("spec").path("unschedulable").asBoolean(false));

        nodeOps.uncordon(null, NODE);
        assertFalse(resources.get(null, "nodes", null, NODE).path("spec").path("unschedulable").asBoolean(false));
    }

    @Test
    void drainCandidatesExcludeDaemonSetsAndTerminalPods()
    {
        var candidates = nodeOps.drainCandidates(null, NODE);

        assertTrue(candidates.stream().noneMatch(pod -> "svclb-traefik-5229349c-c8ctf".equals(
            pod.getMetadata().getName())), "DaemonSet-owned pod must be excluded");
        assertTrue(candidates.stream().allMatch(pod -> pod.getStatus() == null
            || !("Succeeded".equals(pod.getStatus().getPhase()) || "Failed".equals(pod.getStatus().getPhase()))),
            "terminal-phase pods must be excluded");
        assertTrue(candidates.size() > 0, "expected at least one real drain candidate on a cluster with active workloads");
    }
}
