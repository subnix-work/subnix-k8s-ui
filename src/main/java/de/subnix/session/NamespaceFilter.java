package de.subnix.session;

import com.vaadin.quarkus.annotation.VaadinSessionScoped;
import java.io.Serializable;

/**
 * Session-wide selected namespace (null = "All namespaces"), written by
 * the ComboBox in MainLayout's navbar and read by ResourceListView. A
 * session-scoped CDI bean rather than a per-view field because MainLayout
 * (the navbar) and the routed-in ResourceListView are different component
 * instances that both need to see the same selection.
 */
@VaadinSessionScoped
public class NamespaceFilter implements Serializable
{
    private String namespace;

    public String getNamespace()
    {
        return namespace;
    }

    public void setNamespace(String namespace)
    {
        this.namespace = (namespace == null || namespace.isBlank()) ? null : namespace;
    }

    public boolean isAllNamespaces()
    {
        return namespace == null;
    }
}
