package de.subnix.logs;

import io.fabric8.kubernetes.client.KubernetesClientException;
import de.subnix.k8s.KubernetesClientProvider;
import de.subnix.resource.K8sUiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Native log streaming via fabric8's watchLog(OutputStream) -- no polling
 * protocol needed the way the predecessor's LogsWebSocket.tnx required
 * (that was a workaround for a real bug in Tinox's own Mutex/Semaphore,
 * not a fundamental streaming limitation; Java has correct concurrency
 * primitives, so this streams directly). Each line is optionally piped
 * through the vendored `jgrep` binary for JSON log formatting, exactly
 * the same jq-style filter the predecessor used, falling back to the raw
 * line on any failure or non-JSON input -- never silently drops a line.
 */
@ApplicationScoped
public class PodLogService
{
    private static final String JGREP_FILTER = "\"[\" + (.timestamp // .time // \"?\") + \"] \" + "
        + "(.level // .severity // .lvl // \"?\") + \": \" + (.message // .msg // .event // .log // tostring)";

    @Inject
    KubernetesClientProvider provider;

    public LogSession start(String context, String namespace, String pod, String container, boolean formatted,
        Consumer<String> onLine)
    {
        try
        {
            var client = provider.forContext(context);
            var podResource = client.pods().inNamespace(namespace).withName(pod);
            var target = (container == null || container.isBlank()) ? podResource : podResource.inContainer(container);

            var out = new LineSplittingOutputStream(line -> {
                if (line.isEmpty())
                {
                    return;
                }
                onLine.accept(formatted ? formatLine(line) : line);
            });

            var watch = target.usingTimestamps().tailingLines(100).watchLog(out);
            return new LogSession(watch);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    /** Best-effort JSON->readable formatting via the vendored `jgrep` binary; raw line on any failure/timeout/non-JSON input. Package-private for direct testing. */
    static String formatLine(String content)
    {
        try
        {
            Process process = new ProcessBuilder("jgrep", JGREP_FILTER).redirectErrorStream(false).start();
            process.getOutputStream().write(content.getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            boolean finished = process.waitFor(2, TimeUnit.SECONDS);
            if (finished && process.exitValue() == 0)
            {
                String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (!result.isEmpty())
                {
                    return result;
                }
            }
            else if (!finished)
            {
                process.destroyForcibly();
            }
        }
        catch (IOException | InterruptedException e)
        {
            if (e instanceof InterruptedException)
            {
                Thread.currentThread().interrupt();
            }
        }
        return content;
    }
}
