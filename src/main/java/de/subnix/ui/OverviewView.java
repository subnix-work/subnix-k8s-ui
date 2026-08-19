package de.subnix.ui;

import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.FlexLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.Route;
import de.subnix.resource.OverviewInfo;
import de.subnix.resource.OverviewService;
import de.subnix.session.ContextFilter;
import jakarta.inject.Inject;

/**
 * Landing page: cluster-wide stat tiles (nodes/namespaces/pods) plus a
 * pod-phase breakdown row. A one-time load during route construction, not
 * poll-driven -- runs on the regular servlet request thread serving this
 * page load, not the Vert.x event-loop thread that push/poll requests use,
 * so it doesn't need Async offloading the way the poll-driven views from
 * Phase 4 on do (see PLAN.md's "Nicht-blockierende UI-Anbindung").
 */
@Route(value = "", layout = MainLayout.class)
public class OverviewView extends VerticalLayout
{
    @Inject
    public OverviewView(OverviewService overview, ContextFilter contextFilter)
    {
        addClassName("k8sui-shell");
        add(new PageHeader("Overview", "cluster summary"));

        OverviewInfo info;
        try
        {
            info = overview.overview(contextFilter.getContext());
        }
        catch (Exception e)
        {
            Notification.show("Could not reach the cluster: " + e.getMessage());
            info = null;
        }

        if (info == null)
        {
            Paragraph empty = new Paragraph("No data -- cluster unreachable.");
            empty.addClassName("k8sui-empty");
            add(empty);
            setWidthFull();
            return;
        }

        FlexLayout stats = new FlexLayout(
            statTile("Nodes", info.nodeCount()),
            statTile("Namespaces", info.namespaceCount()),
            statTile("Pods", info.podCount()));
        stats.addClassName("k8sui-stat-row");
        add(stats);

        FlexLayout phases = new FlexLayout(
            phasePill("Running", info.podsRunning(), "status-good"),
            phasePill("Pending", info.podsPending(), "status-warning"),
            phasePill("Succeeded", info.podsSucceeded(), "status-good"),
            phasePill("Failed", info.podsFailed(), "status-critical"),
            phasePill("Unknown", info.podsUnknown(), "status-serious"));
        phases.getStyle().set("gap", "0.5rem").set("flex-wrap", "wrap").set("margin-top", "0.5rem");
        add(phases);

        setWidthFull();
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
