package de.subnix.k8s;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One {@link KubernetesClient} per kubeconfig context name, cached and
 * shared across all sessions/requests -- not one per Vaadin session or
 * per request, since each client owns an HTTP/2 connection pool (and,
 * once log/exec streaming is in use, its own threads). Key "" means "no
 * context override", i.e. the kubeconfig's own current-context.
 *
 * <p>Verified live: {@code Config.autoConfigure(name)} does NOT fail on an
 * unknown context name the way {@code kubectl --context} does -- it
 * silently falls back to the kubeconfig's current-context cluster instead
 * (confirmed against a real kubeconfig: an unknown name resolved to the
 * same master URL and returned the same real nodes as the default
 * context). For a UI that can delete/modify resources, silently operating
 * against the wrong cluster on a context-name typo is a real correctness
 * risk, so the name is validated against {@link KubeconfigContexts}
 * up front instead of trusting fabric8's own leniency here.
 */
@ApplicationScoped
public class KubernetesClientProvider
{
    private final Map<String, KubernetesClient> clients = new ConcurrentHashMap<>();

    @Inject
    KubeconfigContexts contexts;

    public KubernetesClient forContext(String contextName)
    {
        String key = contextName == null ? "" : contextName;
        if (!key.isEmpty() && !contexts.contextNames().contains(key))
        {
            throw new IllegalArgumentException("Unknown kubeconfig context: " + key);
        }
        return clients.computeIfAbsent(key, name -> new KubernetesClientBuilder()
            .withConfig(Config.autoConfigure(name.isEmpty() ? null : name))
            .build());
    }

    @PreDestroy
    void closeAll()
    {
        clients.values().forEach(KubernetesClient::close);
    }
}
