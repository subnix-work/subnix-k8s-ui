package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Cross-checked against the real local k3s cluster. Kinds that later
 * phases' tests never mutate (nodes/namespaces/ingresses/storageclasses/
 * clusterroles -- ClusterRole fixtures are self-cleaning, see
 * ResourceServiceYamlTest) are cross-checked against a fixed count
 * recorded when this test was written. Pods and Events are cross-checked
 * against a LIVE `kubectl` query instead of a hardcoded number -- found
 * live: hardcoding those two broke as soon as Phase 6's action tests
 * started creating/scaling/deleting real Deployments in the same shared
 * cluster (pod count shifts, and every action generates real K8s Events
 * as a side effect) -- an unavoidable consequence of testing against a
 * real, shared cluster rather than a mock, not a bug in the kinds
 * themselves.
 */
@QuarkusTest
class ResourceServiceTest
{
    @Inject
    ResourceService resources;

    @Inject
    OverviewService overview;

    @Inject
    EventsService events;

    private static int kubectlCount(String... getArgs)
    {
        try
        {
            List<String> cmd = new ArrayList<>(List.of("kubectl", "get"));
            cmd.addAll(List.of(getArgs));
            cmd.addAll(List.of("-o", "json"));
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes());
            if (process.waitFor() != 0)
            {
                throw new IllegalStateException("kubectl failed: " + output);
            }
            JsonNode root = new ObjectMapper().readTree(output);
            return root.path("items").size();
        }
        catch (Exception e)
        {
            throw new RuntimeException(e);
        }
    }

    @Test
    void listPodsMatchesLiveKubectlCount()
    {
        assertEquals(kubectlCount("pods", "-A"), resources.list(null, "pods").path("items").size());
    }

    @Test
    void listNodesMatchesKubectlCount()
    {
        assertEquals(1, resources.list(null, "nodes").path("items").size());
    }

    @Test
    void listNamespacesMatchesKubectlCount()
    {
        assertEquals(5, resources.list(null, "namespaces").path("items").size());
    }

    @Test
    void namespaceScopedListFiltersCorrectly()
    {
        var subnixPods = resources.list(null, "pods", "subnix").path("items");
        assertFalse(subnixPods.isEmpty());
        subnixPods.forEach(p -> assertEquals("subnix", p.path("metadata").path("namespace").asText()));
    }

    @Test
    void nonStandardPluralKindsWork()
    {
        assertEquals(2, resources.list(null, "ingresses").path("items").size());
        assertEquals(1, resources.list(null, "storageclasses").path("items").size());
        assertEquals(76, resources.list(null, "clusterroles").path("items").size());
    }

    @Test
    void allTwentyOneKindsListWithoutError()
    {
        for (var kind : ResourceKind.ALL)
        {
            var items = resources.list(null, kind.kind()).path("items");
            assertTrue(items.isArray(), kind.kind() + " did not return a list");
        }
    }

    @Test
    void getSingleResourceReturnsRealData()
    {
        var node = resources.get(null, "nodes", null, "archlinux");
        assertEquals("archlinux", node.path("metadata").path("name").asText());
        assertTrue(node.path("status").path("conditions").isArray());
    }

    @Test
    void getMissingResourceThrows404()
    {
        var ex = assertThrows(K8sUiException.class, () -> resources.get(null, "pods", "default", "does-not-exist"));
        assertEquals(404, ex.status());
    }

    @Test
    void overviewCountsMatchKubectl()
    {
        var info = overview.overview(null);
        assertEquals(1, info.nodeCount());
        assertEquals(5, info.namespaceCount());
        assertEquals(kubectlCount("pods", "-A"), info.podCount());
        assertEquals(info.podCount(), info.podsRunning() + info.podsPending() + info.podsSucceeded()
            + info.podsFailed() + info.podsUnknown());
    }

    @Test
    void eventsMatchLiveKubectlCountAndAreSortedDescending()
    {
        var items = events.events(null).path("items");
        assertEquals(kubectlCount("events", "-A"), items.size());
        String previous = null;
        for (var event : items)
        {
            String ts = event.path("lastTimestamp").asText(event.path("eventTime").asText(""));
            if (previous != null && !ts.isEmpty())
            {
                assertTrue(previous.compareTo(ts) >= 0, "expected descending order: " + previous + " before " + ts);
            }
            if (!ts.isEmpty())
            {
                previous = ts;
            }
        }
    }
}
