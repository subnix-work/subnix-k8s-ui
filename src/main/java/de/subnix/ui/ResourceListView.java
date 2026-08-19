package de.subnix.ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.provider.ListDataProvider;
import com.vaadin.flow.data.value.ValueChangeMode;
import com.vaadin.flow.router.BeforeEvent;
import com.vaadin.flow.router.HasUrlParameter;
import com.vaadin.flow.router.Route;
import de.subnix.logs.PodExecService;
import de.subnix.logs.PodLogService;
import de.subnix.resource.MetricsService;
import de.subnix.resource.NodeOperationsService;
import de.subnix.resource.RbacAccessService;
import de.subnix.resource.ResourceKind;
import de.subnix.resource.ResourceService;
import de.subnix.session.ContextFilter;
import de.subnix.session.NamespaceFilter;
import jakarta.inject.Inject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One generic view for every resource kind in ResourceKind.ALL -- the kind
 * comes from the URL ("/resources/pods", "/resources/deployments", ...),
 * not one Java class per kind. Namespace filtering (NamespaceFilter, set
 * via MainLayout's navbar ComboBox), a client-side search field plus a
 * Status ComboBox filter (options populated per-kind from the loaded
 * items, same pattern as EventsView's kind filter), sortable columns
 * (in-memory, via ListDataProvider), a per-kind Status column
 * (ResourceStatus), and 5s
 * auto-refresh via Vaadin's UI poll mechanism -- routed through Async so
 * the repeated poll-triggered cluster call never blocks the Vert.x
 * event-loop/session-lock thread (see PLAN.md's "Nicht-blockierende
 * UI-Anbindung", the actual motivation for this whole port).
 *
 * <p>Detail dialog (click a row), action buttons (scale/restart/delete/
 * cordon/uncordon/drain), and CPU/Memory sparkline columns are added in
 * later phases (5/6/9) -- this view starts list-only, matching PLAN.md's
 * phase breakdown.
 */
@Route(value = "resources", layout = MainLayout.class)
public class ResourceListView extends VerticalLayout implements HasUrlParameter<String>
{
    private static final int POLL_INTERVAL_MS = 5000;
    private static final int METRICS_HISTORY_SIZE = 15;
    private static final String CPU_COLOR = "#22d3ee";
    private static final String MEMORY_COLOR = "#a78bfa";
    private static final String ALL_STATUSES = "All statuses";

    private final ResourceService resources;
    private final NodeOperationsService nodeOps;
    private final PodLogService podLogs;
    private final PodExecService podExec;
    private final MetricsService metricsService;
    private final RbacAccessService rbac;
    private final NamespaceFilter namespaceFilter;
    private final ContextFilter contextFilter;
    private final Async async;

    private String kind;
    private final Grid<JsonNode> grid = new Grid<>();
    private final ListDataProvider<JsonNode> dataProvider = new ListDataProvider<>(new ArrayList<>());
    private final Div headerContainer = new Div();
    private final ComboBox<String> statusFilter = new ComboBox<>();
    private Grid.Column<JsonNode> actionsColumn;
    private String searchText = "";

    // Metric history is kept client-side (the metrics API is stateless per request) -- keyed by
    // node name or "ns/pod" for pods, capped at METRICS_HISTORY_SIZE, appended on every poll tick
    // alongside the resource list refresh. Cleared whenever the URL param (resource kind) changes.
    private final Map<String, Deque<Long>> cpuHistory = new HashMap<>();
    private final Map<String, Deque<Long>> memoryHistory = new HashMap<>();

    @Inject
    public ResourceListView(ResourceService resources, NodeOperationsService nodeOps, PodLogService podLogs,
        PodExecService podExec, MetricsService metricsService, RbacAccessService rbac,
        NamespaceFilter namespaceFilter, ContextFilter contextFilter, Async async)
    {
        this.resources = resources;
        this.nodeOps = nodeOps;
        this.podLogs = podLogs;
        this.podExec = podExec;
        this.metricsService = metricsService;
        this.rbac = rbac;
        this.namespaceFilter = namespaceFilter;
        this.contextFilter = contextFilter;
        this.async = async;

        addClassName("k8sui-shell");
        setWidthFull();
        add(headerContainer);

        TextField search = new TextField();
        search.setPlaceholder("Filter by name...");
        search.addClassName("k8sui-search");
        search.setWidth("18rem");
        search.setValueChangeMode(ValueChangeMode.EAGER);
        search.addValueChangeListener(e -> {
            searchText = e.getValue() == null ? "" : e.getValue().toLowerCase(Locale.ROOT);
            applyFilters();
        });

        statusFilter.setItems(ALL_STATUSES);
        statusFilter.setValue(ALL_STATUSES);
        statusFilter.setWidth("12rem");
        statusFilter.addValueChangeListener(e -> applyFilters());

        HorizontalLayout controls = new HorizontalLayout(search, statusFilter);
        controls.getStyle().set("gap", "0.75rem").set("flex-wrap", "wrap");

        grid.addClassName("k8sui-surface");
        grid.setDataProvider(dataProvider);
        grid.setWidthFull();
        grid.setHeight("70vh");
        grid.addItemClickListener(e -> {
            if (e.getColumn() != actionsColumn)
            {
                openDetail(e.getItem());
            }
        });

        VerticalLayout gridWrap = new VerticalLayout(controls, grid);
        gridWrap.setPadding(false);
        gridWrap.setSpacing(true);

        add(gridWrap);
    }

    @Override
    public void setParameter(BeforeEvent event, String kind)
    {
        this.kind = kind;
        cpuHistory.clear();
        memoryHistory.clear();
        buildColumns();
        loadData();
    }

    private void buildColumns()
    {
        grid.removeAllColumns();
        grid.addColumn(item -> item.path("metadata").path("name").asText(""))
            .setHeader("Name").setAutoWidth(true).setFlexGrow(1).setSortable(true);

        if (ResourceKind.namespaced(kind))
        {
            grid.addColumn(item -> item.path("metadata").path("namespace").asText(""))
                .setHeader("Namespace").setAutoWidth(true).setSortable(true);
        }

        grid.addComponentColumn(item -> {
            ResourceStatus.StatusInfo status = ResourceStatus.describe(kind, item);
            if (status.cssClass().isEmpty())
            {
                return new Span(status.text());
            }
            Span pill = new Span(status.text());
            pill.addClassName("k8sui-status-pill");
            pill.addClassName(status.cssClass());
            return pill;
        }).setHeader("Status").setAutoWidth(true)
            .setComparator(Comparator.comparing(item -> ResourceStatus.describe(kind, item).text()))
            .setSortable(true);

        // Sorted on the raw ISO-8601 creationTimestamp (not the formatted "5d" text) -- ISO-8601
        // UTC timestamps string-sort in the same order they'd chronologically compare in, no
        // Instant.parse() round trip needed just to sort.
        grid.addColumn(item -> AgeFormatter.age(item.path("metadata").path("creationTimestamp").asText("")))
            .setHeader("Age").setAutoWidth(true)
            .setComparator(Comparator.comparing(item -> item.path("metadata").path("creationTimestamp").asText("")))
            .setSortable(true);

        if ("nodes".equals(kind) || "pods".equals(kind))
        {
            grid.addComponentColumn(item -> metricCell(metricKey(item), cpuHistory, CPU_COLOR, Units::cpu))
                .setHeader("CPU").setAutoWidth(true)
                .setComparator(Comparator.comparingLong(item -> latestSample(metricKey(item), cpuHistory)))
                .setSortable(true);
            grid.addComponentColumn(item -> metricCell(metricKey(item), memoryHistory, MEMORY_COLOR, Units::bytes))
                .setHeader("Memory").setAutoWidth(true)
                .setComparator(Comparator.comparingLong(item -> latestSample(metricKey(item), memoryHistory)))
                .setSortable(true);
        }

        actionsColumn = grid.addComponentColumn(this::buildActions).setHeader("Actions").setAutoWidth(true)
            .setFlexGrow(0);
    }

    /** Node name, or "ns/pod" for pods -- matches how cpuHistory/memoryHistory keys are populated in refreshMetricsHistory(). */
    private String metricKey(JsonNode item)
    {
        String name = item.path("metadata").path("name").asText("");
        if ("pods".equals(kind))
        {
            return item.path("metadata").path("namespace").asText("") + "/" + name;
        }
        return name;
    }

    /** -1 sorts rows without a metric sample yet (e.g. right after a poll tick swaps in new items) below any real reading. */
    private static long latestSample(String key, Map<String, Deque<Long>> history)
    {
        Deque<Long> samples = history.get(key);
        return (samples == null || samples.isEmpty()) ? -1L : samples.peekLast();
    }

    private Component metricCell(String key, Map<String, Deque<Long>> history, String color,
        java.util.function.LongFunction<String> format)
    {
        Deque<Long> samples = history.get(key);
        if (samples == null || samples.isEmpty())
        {
            Span empty = new Span("N/A");
            empty.addClassName("k8sui-empty");
            return empty;
        }
        Span value = new Span(format.apply(samples.peekLast()));
        value.getStyle().set("font-variant-numeric", "tabular-nums").set("margin-right", "0.5rem");
        Component chart = Sparkline.build(new ArrayList<>(samples), color, 64, 20, false);
        HorizontalLayout cell = new HorizontalLayout(value, chart);
        cell.setSpacing(false);
        cell.setAlignItems(com.vaadin.flow.component.orderedlayout.FlexComponent.Alignment.CENTER);
        return cell;
    }

    private Component buildActions(JsonNode item)
    {
        String name = item.path("metadata").path("name").asText("");
        String ns = ResourceKind.namespaced(kind)
            ? item.path("metadata").path("namespace").asText("") : ResourceKind.CLUSTER_SCOPED_NS;

        HorizontalLayout actions = new HorizontalLayout();
        actions.getStyle().set("gap", "0.35rem");

        if ("nodes".equals(kind))
        {
            boolean unschedulable = item.path("spec").path("unschedulable").asBoolean(false);
            if (unschedulable)
            {
                actions.add(actionButton("Uncordon", e -> {
                    // Read eagerly here, on the UI thread the click listener runs on -- NOT inside the
                    // Runnable below, which executes on Async's background thread where ContextFilter
                    // (VaadinSessionScoped) is not resolvable. Found live: a first version read it lazily
                    // inside the action lambda and failed with the exact ContextNotActiveException Phase 2's
                    // services already had to be fixed for -- same bug, new call site.
                    String context = contextFilter.getContext();
                    runAction("uncordoning " + name, () -> nodeOps.uncordon(context, name));
                }));
            }
            else
            {
                actions.add(actionButton("Cordon", e -> {
                    String context = contextFilter.getContext();
                    runAction("cordoning " + name, () -> nodeOps.cordon(context, name));
                }));
            }
            Button drain = actionButton("Drain", e -> {
                String context = contextFilter.getContext();
                confirmThen(
                    "Drain node " + name + "?",
                    "Evicts every non-DaemonSet pod on this node. Can take up to two minutes and disrupts anything "
                        + "currently running there.",
                    () -> runAction("draining " + name, () -> nodeOps.drain(context, name)));
            });
            drain.addThemeVariants(ButtonVariant.LUMO_ERROR);
            actions.add(drain);
            return actions;
        }

        if ("pods".equals(kind))
        {
            List<String> containers = new ArrayList<>();
            item.path("spec").path("containers").forEach(c -> containers.add(c.path("name").asText("")));
            String podNs = ns;
            actions.add(actionButton("Logs", e -> {
                try
                {
                    new PodLogsDialog(podLogs, async, contextFilter.getContext(), podNs, name, containers).open();
                }
                catch (Exception ex)
                {
                    Notification.show("Could not open logs: " + ex.getMessage());
                }
            }));
            actions.add(actionButton("Exec", e -> {
                try
                {
                    new PodExecDialog(podExec, async, contextFilter.getContext(), podNs, name, containers).open();
                }
                catch (Exception ex)
                {
                    Notification.show("Could not open exec session: " + ex.getMessage());
                }
            }));
        }

        if (ResourceKind.scalable(kind))
        {
            actions.add(actionButton("Scale", e -> openScaleDialog(ns, name)));
        }
        if (ResourceKind.restartable(kind))
        {
            actions.add(actionButton("Restart", e -> {
                String context = contextFilter.getContext();
                confirmThen(
                    "Restart " + name + "?",
                    "Triggers a rolling restart (spec.template annotation patch, same as `kubectl rollout restart`).",
                    () -> runAction("restarting " + name, () -> resources.restart(context, kind, ns, name)));
            }));
        }

        Button delete = actionButton("Delete", e -> {
            String context = contextFilter.getContext();
            confirmThen(
                "Delete " + name + "?",
                "This cannot be undone.",
                () -> runAction("deleting " + name, () -> resources.delete(context, kind, ns, name)));
        });
        delete.addThemeVariants(ButtonVariant.LUMO_ERROR);
        actions.add(delete);

        return actions;
    }

    private static Button actionButton(String label,
        com.vaadin.flow.component.ComponentEventListener<com.vaadin.flow.component.ClickEvent<Button>> listener)
    {
        Button button = new Button(label, listener);
        button.addThemeVariants(ButtonVariant.LUMO_SMALL, ButtonVariant.LUMO_TERTIARY);
        return button;
    }

    private void confirmThen(String header, String text, Runnable action)
    {
        ConfirmDialog confirm = new ConfirmDialog();
        confirm.setHeader(header);
        confirm.setText(text);
        confirm.setCancelable(true);
        confirm.setConfirmText("Confirm");
        confirm.setConfirmButtonTheme("error primary");
        confirm.addConfirmListener(e -> action.run());
        confirm.open();
    }

    /**
     * Routes the actual cluster call through Async, same as loadData() --
     * even though this runs from a button click rather than a poll tick,
     * once @Push is active (it is, app-wide, from Phase 3 on) ALL server
     * round trips including click events are delivered over the same
     * push channel/thread pool that poll responses use, not a plain
     * per-request servlet thread. Drain in particular can take up to two
     * minutes; running that inline would hold up that shared channel for
     * the whole duration.
     */
    private void runAction(String description, Runnable action)
    {
        UI ui = UI.getCurrent();
        async.run(ui,
            () -> {
                action.run();
                return null;
            },
            ignored -> {
                Notification success = Notification.show("Done: " + description + ".");
                success.addThemeVariants(NotificationVariant.LUMO_SUCCESS);
                loadData();
            },
            error -> {
                Notification errorNotification = Notification.show(
                    "Failed " + description + ": " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                errorNotification.addThemeVariants(NotificationVariant.LUMO_ERROR);
            });
    }

    private void openScaleDialog(String ns, String name)
    {
        Dialog dialog = new Dialog();
        dialog.setHeaderTitle("Scale " + name);

        IntegerField replicasField = new IntegerField("Replicas");
        replicasField.setMin(0);
        replicasField.setStepButtonsVisible(true);
        replicasField.setValue(1);

        String scaleKind = kind;
        Button confirm = new Button("Scale", e -> {
            Integer replicas = replicasField.getValue();
            if (replicas == null)
            {
                return;
            }
            dialog.close();
            String context = contextFilter.getContext();
            runAction("scaling " + name + " to " + replicas, () -> resources.scale(context, scaleKind, ns, name, replicas));
        });
        confirm.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
        Button cancel = new Button("Cancel", e -> dialog.close());

        dialog.add(replicasField);
        dialog.getFooter().add(cancel, confirm);
        dialog.open();
    }

    private void loadData()
    {
        String label = ResourceKind.ALL.stream().filter(k -> k.kind().equals(kind))
            .map(ResourceKind::label).findFirst().orElse(kind);
        String subtitleText = namespaceFilter.isAllNamespaces()
            ? "all namespaces" : "namespace: " + namespaceFilter.getNamespace();
        headerContainer.removeAll();
        headerContainer.add(new PageHeader(label, subtitleText));

        UI ui = UI.getCurrent();
        String context = contextFilter.getContext();
        String currentKind = kind;
        String namespace = namespaceFilter.isAllNamespaces() ? null : namespaceFilter.getNamespace();

        async.run(ui,
            () -> resources.list(context, currentKind, namespace),
            result -> {
                List<JsonNode> items = new ArrayList<>();
                result.path("items").forEach(items::add);

                Set<String> statuses = new LinkedHashSet<>();
                statuses.add(ALL_STATUSES);
                for (JsonNode item : items)
                {
                    statuses.add(ResourceStatus.describe(currentKind, item).text());
                }
                String currentStatus = statusFilter.getValue();
                statusFilter.setItems(statuses);
                statusFilter.setValue(statuses.contains(currentStatus) ? currentStatus : ALL_STATUSES);

                dataProvider.getItems().clear();
                dataProvider.getItems().addAll(items);
                applyFilters();
            },
            error -> Notification.show("Could not load " + currentKind + ": " + error.getMessage()));

        if ("nodes".equals(currentKind) || "pods".equals(currentKind))
        {
            refreshMetricsHistory(ui, context, currentKind, namespace);
        }
    }

    /** Best-effort: a metrics fetch failure must never break the resource grid itself (metrics-server being down/absent is a defined, normal case -- see MetricsService -- any other failure just leaves that tick's sparklines stale). */
    private void refreshMetricsHistory(UI ui, String context, String currentKind, String namespace)
    {
        if ("nodes".equals(currentKind))
        {
            async.run(ui,
                () -> metricsService.nodeMetrics(context),
                metricsList -> metricsList.forEach(m -> {
                    appendSample(cpuHistory, m.name(), m.cpuMillicores());
                    appendSample(memoryHistory, m.name(), m.memoryBytes());
                }),
                error -> { });
        }
        else
        {
            async.run(ui,
                () -> metricsService.podMetrics(context, namespace),
                metricsList -> metricsList.forEach(m -> {
                    String key = m.namespace() + "/" + m.pod();
                    appendSample(cpuHistory, key, m.cpuMillicores());
                    appendSample(memoryHistory, key, m.memoryBytes());
                }),
                error -> { });
        }
    }

    private static void appendSample(Map<String, Deque<Long>> history, String key, long value)
    {
        Deque<Long> samples = history.computeIfAbsent(key, k -> new ArrayDeque<>());
        samples.addLast(value);
        while (samples.size() > METRICS_HISTORY_SIZE)
        {
            samples.removeFirst();
        }
    }

    private void openDetail(JsonNode item)
    {
        String itemNamespace = ResourceKind.namespaced(kind)
            ? item.path("metadata").path("namespace").asText("") : ResourceKind.CLUSTER_SCOPED_NS;
        String itemName = item.path("metadata").path("name").asText("");
        new ResourceDetailDialog(resources, metricsService, rbac, async, contextFilter.getContext(), kind,
            itemNamespace, itemName, this::loadData).open();
    }

    private void applyFilters()
    {
        String status = statusFilter.getValue();
        dataProvider.setFilter(item -> {
            if (status != null && !ALL_STATUSES.equals(status)
                && !status.equals(ResourceStatus.describe(kind, item).text()))
            {
                return false;
            }
            return item.path("metadata").path("name").asText("").toLowerCase(Locale.ROOT).contains(searchText);
        });
    }

    @Override
    protected void onAttach(com.vaadin.flow.component.AttachEvent attachEvent)
    {
        UI ui = attachEvent.getUI();
        ui.setPollInterval(POLL_INTERVAL_MS);
        ui.addPollListener(e -> loadData());
    }

    @Override
    protected void onDetach(com.vaadin.flow.component.DetachEvent detachEvent)
    {
        detachEvent.getUI().setPollInterval(-1);
    }
}
