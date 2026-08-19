package de.subnix.resource;

import io.fabric8.kubernetes.client.KubernetesClientException;

/**
 * Retries a `.edit(...)`-style call a few times on HTTP 409 ("the object
 * has been modified; please apply your changes to the latest version and
 * try again") -- found live: a plain single-attempt `edit()` right after
 * creating a Deployment failed with exactly this conflict, because the
 * Deployment controller was concurrently writing status updates
 * (observedGeneration, status.replicas, ...) between edit()'s read and
 * its patch. This is normal, expected K8s optimistic-concurrency
 * behavior under concurrent writers, not a fabric8 bug -- client-go
 * (and `kubectl rollout restart` itself) handle it the same way, via a
 * small bounded retry that re-fetches and reapplies on each attempt.
 */
final class RetryOnConflict
{
    private static final int MAX_ATTEMPTS = 5;

    private RetryOnConflict()
    {
    }

    static void run(Runnable action)
    {
        KubernetesClientException lastConflict = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)
        {
            try
            {
                action.run();
                return;
            }
            catch (KubernetesClientException e)
            {
                if (e.getCode() != 409)
                {
                    throw e;
                }
                lastConflict = e;
            }
        }
        throw lastConflict;
    }
}
