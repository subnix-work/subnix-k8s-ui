package de.subnix.logs;

import static org.junit.jupiter.api.Assertions.assertTrue;

import de.subnix.resource.ResourceService;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Regression test for a real, deeply-hidden bug found live: fabric8's
 * internal InputStreamPumper wrapper (InputStreamPumper$1, only visible
 * by decompiling -- not documented) gates every read() call on
 * available() > 0 first; without overriding available() on the custom
 * stdin InputStream, every typed keystroke sat queued forever while the
 * pumper endlessly polled a value that stayed 0. See QueueInputStream's
 * Javadoc for the full story. This test exercises the real round trip
 * end to end against a real pod on the local k3s cluster, so a
 * regression here fails loudly instead of silently doing nothing (which
 * is exactly how this bug behaved in the browser -- no error, no
 * exception, just a terminal that never echoed anything).
 */
@QuarkusTest
class PodExecServiceTest
{
    private static final String POD_NAME = "k8sui-phase8-exec-service-test";
    private static final String POD_YAML = """
        apiVersion: v1
        kind: Pod
        metadata:
          name: %s
          namespace: default
        spec:
          containers:
          - name: nginx
            image: nginx
        """.formatted(POD_NAME);

    @Inject
    PodExecService exec;

    @Inject
    ResourceService resources;

    @BeforeEach
    void createFixture()
    {
        resources.applyYaml(null, "default", POD_YAML);
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline))
        {
            var pod = resources.get(null, "pods", "default", POD_NAME);
            if ("Running".equals(pod.path("status").path("phase").asText("")))
            {
                return;
            }
            sleep(500);
        }
        throw new IllegalStateException("test pod never became Running");
    }

    @AfterEach
    void deleteFixture()
    {
        resources.delete(null, "pods", "default", POD_NAME);
    }

    @Test
    void execRoundTripsARealCommandThroughARealRemotePty()
    {
        var received = new CopyOnWriteArrayList<String>();
        try (ExecSession session = exec.start(null, "default", POD_NAME, "", "/bin/sh",
            received::add))
        {
            sleep(1000); // let the shell prompt settle
            session.write("echo real-terminal-works\r");
            waitUntilContains(received, "real-terminal-works", Duration.ofSeconds(10));
        }

        String combined = String.join("", received);
        assertTrue(combined.contains("real-terminal-works"),
            "expected the echoed command output in: " + combined);
    }

    private static void waitUntilContains(CopyOnWriteArrayList<String> received, String needle, Duration timeout)
    {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline))
        {
            if (String.join("", received).contains(needle))
            {
                return;
            }
            sleep(200);
        }
    }

    private static void sleep(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
