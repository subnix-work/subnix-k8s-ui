package de.subnix.resource;

import jakarta.enterprise.context.ApplicationScoped;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs `helm` via ProcessBuilder (argv-based, no shell) -- the one
 * deliberate exception to "no more CLI subprocesses" in this port, since
 * no mature Java Helm client exists with adequate parity for release
 * list/status/values/uninstall. `KUBECONFIG` is inherited from this
 * process's own environment same as fabric8 itself resolves it, so helm
 * targets the same cluster with no extra wiring. Context is passed as
 * `helm --kube-context {ctx} ...` (helm's own flag name, not kubectl's
 * `--context`), same "every call site decides explicitly" reasoning as
 * the rest of this app.
 */
@ApplicationScoped
public class HelmRunner
{
    public record Result(int exitCode, String stdout, String stderr, boolean timedOut)
    {
        public boolean success()
        {
            return !timedOut && exitCode == 0;
        }
    }

    public Result run(List<String> args, String context)
    {
        return runWithTimeout(args, context, 15_000);
    }

    /**
     * Reads stdout/stderr on their own threads WHILE waiting for the
     * process, not after -- found live: `helm status` on a real release
     * with many resources produces ~420KB of JSON, well past the OS pipe
     * buffer size (typically 64KB on Linux). Reading only after
     * waitFor() returns is the classic ProcessBuilder deadlock: the
     * child blocks writing once its stdout pipe fills, so it never
     * exits, so waitFor() just times out waiting for a process that is
     * actually stuck waiting on US to read.
     */
    public Result runWithTimeout(List<String> args, String context, long timeoutMs)
    {
        List<String> argv = new ArrayList<>();
        argv.add("helm");
        if (context != null && !context.isBlank())
        {
            argv.add("--kube-context");
            argv.add(context);
        }
        argv.addAll(args);

        try
        {
            Process process = new ProcessBuilder(argv).start();
            process.getOutputStream().close();

            ByteArrayOutputStream stdoutBuffer = new ByteArrayOutputStream();
            ByteArrayOutputStream stderrBuffer = new ByteArrayOutputStream();
            Thread stdoutThread = new Thread(() -> copyTo(process.getInputStream(), stdoutBuffer), "helm-stdout");
            Thread stderrThread = new Thread(() -> copyTo(process.getErrorStream(), stderrBuffer), "helm-stderr");
            stdoutThread.setDaemon(true);
            stderrThread.setDaemon(true);
            stdoutThread.start();
            stderrThread.start();

            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished)
            {
                process.destroyForcibly();
                stdoutThread.join(1000);
                stderrThread.join(1000);
                return new Result(-1, "", "", true);
            }
            stdoutThread.join();
            stderrThread.join();
            return new Result(process.exitValue(), stdoutBuffer.toString(StandardCharsets.UTF_8),
                stderrBuffer.toString(StandardCharsets.UTF_8), false);
        }
        catch (IOException | InterruptedException e)
        {
            if (e instanceof InterruptedException)
            {
                Thread.currentThread().interrupt();
            }
            return new Result(-1, "", String.valueOf(e.getMessage()), false);
        }
    }

    private static void copyTo(InputStream in, ByteArrayOutputStream out)
    {
        try
        {
            in.transferTo(out);
        }
        catch (IOException ignored)
        {
            // Stream closed because the process was destroyed after a timeout -- nothing more to read.
        }
    }
}
