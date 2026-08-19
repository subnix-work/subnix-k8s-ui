package de.subnix.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.fabric8.kubernetes.client.KubernetesClientException;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

/**
 * Runs against the real local k3s cluster (whatever KUBECONFIG/~/.kube/config
 * resolves to in this environment) -- Phase 1/13's own discipline of
 * verifying against a real cluster rather than mocking it away.
 */
@QuarkusTest
class KubernetesClientProviderTest
{
    @Inject
    KubernetesClientProvider provider;

    @Inject
    KubeconfigContexts contexts;

    @Test
    void defaultContextListsRealNodes()
    {
        var nodes = provider.forContext(null).nodes().list().getItems();
        assertFalse(nodes.isEmpty(), "expected at least one real node from the local cluster");
    }

    @Test
    void sameContextNameReturnsCachedClient()
    {
        assertSame(provider.forContext("default"), provider.forContext("default"));
    }

    @Test
    void nullAndEmptyContextShareTheDefaultClient()
    {
        assertSame(provider.forContext(null), provider.forContext(""));
    }

    @Test
    void unknownContextNameFailsClearly()
    {
        // fabric8's own Config.autoConfigure(name) does NOT throw on an unknown
        // name -- verified live, it silently falls back to the current-context
        // cluster instead. KubernetesClientProvider adds its own validation on
        // top specifically to catch this (see its class Javadoc).
        assertThrows(IllegalArgumentException.class,
            () -> provider.forContext("does-not-exist-in-kubeconfig"));
    }

    @Test
    void kubeconfigListsRealContextNames()
    {
        var names = contexts.contextNames();
        assertTrue(names.contains("default"), "expected the real k3s context 'default' in " + names);
        assertEquals("default", contexts.currentContextName());
    }
}
