package de.subnix.session;

import com.vaadin.quarkus.annotation.VaadinSessionScoped;
import java.io.Serializable;

/**
 * Session-wide selected kubeconfig context (null = the kubeconfig's own
 * current-context, no override). Per-call context, not a global
 * `kubectl config use-context`-style mutation -- multiple concurrent UI
 * sessions must be able to pick different contexts independently without
 * racing on shared state. Every service resolves its
 * {@link de.subnix.k8s.KubernetesClientProvider} client from this filter
 * as its first step.
 */
@VaadinSessionScoped
public class ContextFilter implements Serializable
{
    private String context;

    public String getContext()
    {
        return context;
    }

    public void setContext(String context)
    {
        this.context = (context == null || context.isBlank()) ? null : context;
    }

    public boolean isDefault()
    {
        return context == null;
    }
}
