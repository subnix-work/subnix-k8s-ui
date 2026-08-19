package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.applayout.AppLayout;
import com.vaadin.flow.component.applayout.DrawerToggle;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.icon.Icon;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.sidenav.SideNav;
import com.vaadin.flow.component.sidenav.SideNavItem;
import com.vaadin.flow.router.RouterLayout;
import de.subnix.k8s.KubeconfigContexts;
import de.subnix.k8s.KubernetesClientProvider;
import de.subnix.resource.ResourceKind;
import de.subnix.resource.ResourceService;
import de.subnix.session.ContextFilter;
import de.subnix.session.NamespaceFilter;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The nav shell every view routes into (@Route(..., layout =
 * MainLayout.class)): a context ComboBox (kubeconfig context selection,
 * ContextFilter) and a namespace ComboBox (NamespaceFilter) in the navbar,
 * plus one SideNav entry per ResourceKind grouped by navGroup, each
 * pointing at the single generic ResourceListView's parameterized route
 * ("resources/pods", "resources/deployments", ...) once that view exists
 * (Phase 4). Only "Overview" is wired as a SideNav item for now -- Events/
 * Helm Releases are added once those views exist (Phase 10/11), same
 * "no dead links to not-yet-existing views" rule the predecessor followed.
 */
public class MainLayout extends AppLayout implements RouterLayout
{
    @Inject
    public MainLayout(KubernetesClientProvider provider, KubeconfigContexts kubeconfigContexts,
        ResourceService resources, NamespaceFilter namespaceFilter, ContextFilter contextFilter, Async async)
    {
        DrawerToggle toggle = new DrawerToggle();

        Span title = new Span("subnix-k8s-ui");
        title.addClassName("k8sui-nav-title");

        ComboBox<String> contextBox = new ComboBox<>();
        contextBox.setPlaceholder("kubeconfig default context");
        contextBox.addClassName("k8sui-search");
        contextBox.setClearButtonVisible(true);
        contextBox.setWidth("14rem");
        contextBox.setItems(loadContexts(kubeconfigContexts));
        contextBox.setValue(contextFilter.getContext());
        contextBox.addValueChangeListener(e -> {
            contextFilter.setContext(e.getValue());
            UI.getCurrent().getPage().reload();
        });

        ComboBox<String> namespaceBox = new ComboBox<>();
        namespaceBox.setPlaceholder("All namespaces");
        namespaceBox.addClassName("k8sui-search");
        namespaceBox.setClearButtonVisible(true);
        namespaceBox.setWidth("14rem");
        namespaceBox.setValue(namespaceFilter.getNamespace());
        namespaceBox.addValueChangeListener(e -> {
            namespaceFilter.setNamespace(e.getValue());
            UI.getCurrent().getPage().reload();
        });

        addToNavbar(toggle, title, contextBox, namespaceBox);

        SideNav nav = new SideNav();
        nav.addItem(navItem("Overview", OverviewView.class, VaadinIcon.DASHBOARD));
        nav.addItem(navItem("Events", EventsView.class, VaadinIcon.BELL));
        nav.addItem(navItem("Helm Releases", HelmReleasesView.class, VaadinIcon.PACKAGE));

        Map<String, SideNavItem> groups = new LinkedHashMap<>();
        for (ResourceKind rk : ResourceKind.ALL)
        {
            SideNavItem group = groups.computeIfAbsent(rk.navGroup(), g -> {
                SideNavItem groupItem = new SideNavItem(g);
                groupItem.setExpanded(true);
                nav.addItem(groupItem);
                return groupItem;
            });
            group.addItem(new SideNavItem(rk.label(), "resources/" + rk.kind()));
        }

        addToDrawer(nav);

        // Deferred via Async: with @Push active app-wide, this constructor
        // runs on the push channel for every single navigation (MainLayout
        // wraps every route) -- calling the cluster synchronously here held
        // the VaadinSession lock on the Vert.x thread for the whole
        // version-check + namespace-list round trip, tripping
        // BlockedThreadChecker on large clusters. Two independent try/catch
        // outcomes (unreachable vs. namespaces-failed-to-load) are preserved
        // via NavbarLoad so the distinct error messages survive the move.
        UI ui = UI.getCurrent();
        async.run(ui,
            () -> loadNavbarData(provider, resources, contextFilter),
            result -> {
                namespaceBox.setItems(result.namespaces());
                if (result.errorMessage() != null)
                {
                    Notification n = Notification.show(result.errorMessage(), 8000, Notification.Position.MIDDLE);
                    n.addThemeVariants(NotificationVariant.LUMO_ERROR);
                }
            },
            error -> {
                Notification n = Notification.show(
                    "Cannot reach the Kubernetes cluster: " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                n.addThemeVariants(NotificationVariant.LUMO_ERROR);
            });
    }

    private record NavbarLoad(List<String> namespaces, String errorMessage)
    {
    }

    private static NavbarLoad loadNavbarData(KubernetesClientProvider provider, ResourceService resources,
        ContextFilter contextFilter)
    {
        try
        {
            provider.forContext(contextFilter.getContext()).getKubernetesVersion();
        }
        catch (Exception e)
        {
            return new NavbarLoad(List.of(), "Cannot reach the Kubernetes cluster: " + e.getMessage());
        }
        try
        {
            return new NavbarLoad(loadNamespaces(resources, contextFilter.getContext()), null);
        }
        catch (Exception e)
        {
            return new NavbarLoad(List.of(), "Could not load namespaces: " + e.getMessage());
        }
    }

    private static List<String> loadContexts(KubeconfigContexts kubeconfigContexts)
    {
        try
        {
            return kubeconfigContexts.contextNames();
        }
        catch (Exception e)
        {
            Notification.show("Could not load kubeconfig contexts: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    private static List<String> loadNamespaces(ResourceService resources, String context)
    {
        List<String> namespaces = new ArrayList<>();
        resources.list(context, "namespaces").path("items")
            .forEach(item -> namespaces.add(item.path("metadata").path("name").asText("")));
        return namespaces;
    }

    private static SideNavItem navItem(String label, Class<? extends com.vaadin.flow.component.Component> view,
        VaadinIcon icon)
    {
        SideNavItem item = new SideNavItem(label, view);
        item.setPrefixComponent(new Icon(icon));
        return item;
    }
}
