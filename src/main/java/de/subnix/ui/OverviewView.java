package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.FlexLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.Route;
import de.subnix.resource.OverviewInfo;
import de.subnix.resource.OverviewService;
import de.subnix.session.ContextFilter;
import jakarta.inject.Inject;

/**
 * Landing page: cluster-wide stat tiles (nodes/namespaces/pods) plus a
 * pod-phase breakdown row. Renders a loading placeholder immediately, then
 * fetches via Async -- with @Push active app-wide, even this route's own
 * construction runs on the push channel/thread pool, not a plain per-request
 * servlet thread (see Async's class comment and MainLayout, which had the
 * same wrong assumption), so the cluster-wide overview() call (a pods list
 * across every namespace) must not run inline here.
 */
@Route(value = "", layout = MainLayout.class)
public class OverviewView extends VerticalLayout
{
    private final VerticalLayout content = new VerticalLayout();

    @Inject
    public OverviewView(OverviewService overview, ContextFilter contextFilter, Async async)
    {
        addClassName("k8sui-shell");
        add(new PageHeader("Overview", "cluster summary"));

        content.setPadding(false);
        content.setSpacing(false);
        add(content);
        setWidthFull();

        Paragraph loading = new Paragraph("Loading...");
        loading.addClassName("k8sui-empty");
        content.add(loading);

        UI ui = UI.getCurrent();
        async.run(ui,
            () -> overview.overview(contextFilter.getContext()),
            this::render,
            error -> {
                Notification n = Notification.show(
                    "Could not reach the cluster: " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                n.addThemeVariants(NotificationVariant.LUMO_ERROR);
                content.removeAll();
                Paragraph empty = new Paragraph("No data -- cluster unreachable.");
                empty.addClassName("k8sui-empty");
                content.add(empty);
            });
    }

    private void render(OverviewInfo info)
    {
        content.removeAll();

        FlexLayout stats = new FlexLayout(
            statTile("Nodes", info.nodeCount()),
            statTile("Namespaces", info.namespaceCount()),
            statTile("Pods", info.podCount()));
        stats.addClassName("k8sui-stat-row");
        content.add(stats);

        FlexLayout phases = new FlexLayout(
            phasePill("Running", info.podsRunning(), "status-good"),
            phasePill("Pending", info.podsPending(), "status-warning"),
            phasePill("Succeeded", info.podsSucceeded(), "status-good"),
            phasePill("Failed", info.podsFailed(), "status-critical"),
            phasePill("Unknown", info.podsUnknown(), "status-serious"));
        phases.getStyle().set("gap", "0.5rem").set("flex-wrap", "wrap").set("margin-top", "0.5rem");
        content.add(phases);
    }

    private static Div statTile(String label, long value)
    {
        Div tile = new Div();
        tile.addClassName("k8sui-surface");
        tile.addClassName("k8sui-stat-tile");

        Paragraph labelEl = new Paragraph(label);
        labelEl.addClassName("k8sui-stat-label");

        Paragraph valueEl = new Paragraph(Long.toString(value));
        valueEl.addClassName("k8sui-stat-value");

        tile.add(labelEl, valueEl);
        return tile;
    }

    private static Span phasePill(String label, long count, String statusClass)
    {
        Span pill = new Span("● " + label + ": " + count);
        pill.addClassName("k8sui-status-pill");
        pill.addClassName(statusClass);
        return pill;
    }
}
