package de.subnix.logs;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Forwards every write() chunk to the consumer immediately, no
 * line-buffering -- unlike log tailing, exec output is raw interactive
 * terminal bytes (partial ANSI escape sequences, prompts with no
 * trailing newline, ...); waiting for '\n' the way log streaming does
 * would break real-time terminal rendering.
 */
public class ImmediateOutputStream extends OutputStream
{
    private final Consumer<String> onData;

    public ImmediateOutputStream(Consumer<String> onData)
    {
        this.onData = onData;
    }

    @Override
    public void write(int b)
    {
        onData.accept(new String(new byte[] {(byte) b}, StandardCharsets.UTF_8));
    }

    @Override
    public void write(byte[] b, int off, int len)
    {
        onData.accept(new String(b, off, len, StandardCharsets.UTF_8));
    }
}
