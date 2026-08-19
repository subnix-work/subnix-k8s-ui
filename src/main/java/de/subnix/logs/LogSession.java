package de.subnix.logs;

import io.fabric8.kubernetes.client.dsl.LogWatch;

/** Handle for a running log-tail -- closes the underlying LogWatch (and its socket) when the dialog closes. */
public final class LogSession implements AutoCloseable
{
    private final LogWatch watch;

    LogSession(LogWatch watch)
    {
        this.watch = watch;
    }

    @Override
    public void close()
    {
        watch.close();
    }
}
