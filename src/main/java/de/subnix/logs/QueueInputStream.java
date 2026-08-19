package de.subnix.logs;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * A blocking, producer/consumer InputStream for exec stdin -- NOT a
 * {@link java.io.PipedInputStream}. Found live: fabric8's
 * PodOperationsImpl.checkForPiped(...) explicitly rejects any
 * PipedInputStream/PipedOutputStream instance passed to readingInput(...)
 * (throws "Piped streams should not be used"), checked via a literal
 * instanceof against those two concrete classes -- not a behavioral
 * check, so any other InputStream implementation with the same
 * producer/consumer shape works fine.
 */
final class QueueInputStream extends InputStream
{
    private final BlockingQueue<Integer> queue = new LinkedBlockingQueue<>();
    private boolean eof = false;

    void offer(byte[] data, int off, int len)
    {
        for (int i = off; i < off + len; i++)
        {
            queue.offer(data[i] & 0xFF);
        }
    }

    void closeSource()
    {
        queue.offer(-1);
    }

    /**
     * Overridden because fabric8's {@code InputStreamPumper}'s internal
     * interruptible wrapper (found live via decompiling
     * {@code InputStreamPumper$1}) gates every read on {@code available()
     * > 0} first -- if that's false it just sleeps 50ms and checks again,
     * NEVER calling {@code read(byte[], int, int)} at all. Since
     * {@link InputStream}'s default {@code available()} always returns 0,
     * every typed keystroke sat in the queue forever, silently, with the
     * pumper endlessly polling a value that never became positive. This
     * was the actual root cause of exec input never reaching the
     * container -- not the read() blocking behavior below (which is a
     * real, separate correctness fix, but moot without this one).
     */
    @Override
    public synchronized int available()
    {
        return queue.size();
    }

    @Override
    public synchronized int read() throws IOException
    {
        if (eof)
        {
            return -1;
        }
        try
        {
            int b = queue.take();
            if (b == -1)
            {
                eof = true;
                return -1;
            }
            return b;
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for exec stdin", e);
        }
    }

    /**
     * Overridden because {@link InputStream}'s default multi-byte read()
     * blocks until the ENTIRE requested length is available -- found
     * live: fabric8's InputStreamPumper reads with a large buffer, so a
     * single typed keystroke never got flushed to the remote exec channel
     * at all, it just sat waiting for enough further bytes to fill that
     * buffer. Real streaming semantics (like a socket or a real pipe):
     * block until AT LEAST ONE byte is available, then return immediately
     * with whatever is already queued beyond that, up to len.
     */
    @Override
    public synchronized int read(byte[] b, int off, int len) throws IOException
    {
        if (len == 0)
        {
            return 0;
        }
        int first = read();
        if (first == -1)
        {
            return -1;
        }
        b[off] = (byte) first;
        int count = 1;
        while (count < len)
        {
            Integer next = queue.poll();
            if (next == null)
            {
                break;
            }
            if (next == -1)
            {
                eof = true;
                break;
            }
            b[off + count] = (byte) (int) next;
            count++;
        }
        return count;
    }
}
