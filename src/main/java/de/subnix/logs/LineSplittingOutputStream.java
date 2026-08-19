package de.subnix.logs;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * fabric8's watchLog(OutputStream) writes raw bytes as they arrive over
 * the log stream, not necessarily line-aligned per write() call --
 * buffers until a '\n' is seen and emits one decoded line at a time.
 */
class LineSplittingOutputStream extends OutputStream
{
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final Consumer<String> onLine;

    LineSplittingOutputStream(Consumer<String> onLine)
    {
        this.onLine = onLine;
    }

    @Override
    public synchronized void write(int b)
    {
        if (b == '\n')
        {
            emit();
        }
        else
        {
            buffer.write(b);
        }
    }

    @Override
    public synchronized void write(byte[] b, int off, int len)
    {
        for (int i = off; i < off + len; i++)
        {
            write(b[i]);
        }
    }

    private void emit()
    {
        String line = buffer.toString(StandardCharsets.UTF_8);
        buffer.reset();
        onLine.accept(line);
    }
}
