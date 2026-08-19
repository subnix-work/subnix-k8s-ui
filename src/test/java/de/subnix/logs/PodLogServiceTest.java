package de.subnix.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** Streams real, live logs from a real pod on the local k3s cluster (kube-system/coredns, plain-text logger). */
@QuarkusTest
class PodLogServiceTest
{
    @Inject
    PodLogService logs;

    @Test
    void streamsRealLogLinesFromARealPod()
    {
        List<String> received = new CopyOnWriteArrayList<>();
        String podName = "coredns-76c974cb66-24j6j";

        try (LogSession session = logs.start(null, "kube-system", podName, "", false, received::add))
        {
            Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
            while (received.isEmpty() && Instant.now().isBefore(deadline))
            {
                try
                {
                    Thread.sleep(200);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        assertFalse(received.isEmpty(), "expected at least one real log line from " + podName);
    }

    @Test
    void formatLineConvertsJsonToReadableForm()
    {
        String json = "{\"timestamp\":\"2026-01-01T00:00:00Z\",\"level\":\"INFO\",\"message\":\"hello world\"}";
        assertEquals("[2026-01-01T00:00:00Z] INFO: hello world", PodLogService.formatLine(json));
    }

    @Test
    void formatLineFallsBackToRawOnNonJsonInput()
    {
        String raw = "this is not json";
        assertEquals(raw, PodLogService.formatLine(raw));
    }

    @Test
    void formatLineUsesEventFieldFallback()
    {
        // authentik's structlog-based logger uses "event" instead of "message" -- found live in the
        // predecessor's own Phase 7 verification, carried over as a regression check here.
        String json = "{\"timestamp\":\"2026-01-01T00:00:00Z\",\"level\":\"info\",\"event\":\"user logged in\"}";
        assertTrue(PodLogService.formatLine(json).contains("user logged in"));
    }
}
