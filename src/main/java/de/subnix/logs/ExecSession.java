package de.subnix.logs;

import io.fabric8.kubernetes.client.dsl.ExecWatch;
import java.nio.charset.StandardCharsets;

/** Handle for a running interactive exec -- write(data) forwards keystrokes, close() tears down both the stdin queue and the ExecWatch. */
public final class ExecSession implements AutoCloseable
{
    private final ExecWatch watch;
    private final QueueInputStream stdin;

    ExecSession(ExecWatch watch, QueueInputStream stdin)
    {
        this.watch = watch;
        this.stdin = stdin;
    }

    public void write(String data)
    {
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        stdin.offer(bytes, 0, bytes.length);
    }

    @Override
    public void close()
    {
        stdin.closeSource();
        watch.close();
    }
}
