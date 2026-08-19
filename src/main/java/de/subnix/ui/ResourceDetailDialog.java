package de.subnix.ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.vaadin.flow.component.AttachEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.DetachEvent;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.tabs.Tab;
import com.vaadin.flow.component.tabs.Tabs;
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.provider.ListDataProvider;
import com.vaadin.flow.data.value.ValueChangeMode;
import com.vaadin.flow.shared.Registration;
import de.subnix.resource.AccessEntry;
import de.subnix.resource.MetricsService;
import de.subnix.resource.RbacAccessService;
import de.subnix.resource.ResourceKind;
import de.subnix.resource.ResourceService;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Resource detail view: a structured "Details" tab (labels, annotations,
 * owner references), a "YAML" tab (view + edit + Apply, via
 * ResourceService.applyYaml -- fabric8 Server-Side Apply, see that
 * method's Javadoc for the two live-found gotchas it works around), --
 * for pods/nodes -- a "Metrics" tab with bigger CPU/Memory charts, and --
 * for serviceaccounts -- an "Access" tab (RbacAccessService, Phase 12).
 * Opened from a ResourceListView grid row click; `namespace` is already
 * resolved to either the item's real namespace or
 * ResourceKind.CLUSTER_SCOPED_NS.
 *
 * <p>Secrets: the YAML tab does NOT eagerly fetch/render for kind ==
 * "secrets" -- a "Reveal" button gates the fetch, so raw secret data is
 * never even requested until the user explicitly asks for it.
 */
public class ResourceDetailDialog extends Dialog
{
    private final ResourceService resources;
    private final MetricsService metrics;
    private final RbacAccessService rbac;
    private final Async async;
    private final String context;
    private final String kind;
    private final String namespace;
    private final String name;
    private final Runnable onApplied;
    private final boolean hasMetrics;
    private final boolean hasAccess;

    private final Div detailsPanel = new Div();
    private final Div yamlPanel = new Div();
    private final Div metricsPanel = new Div();
    private final Div accessPanel = new Div();

    // Local rolling history, independent of ResourceListView's own -- this dialog is a separate
    // lifecycle (opened/closed per click), keyed by "node" for a single node or by container name
    // for a pod's per-container breakdown.
    private final Map<String, Deque<Long>> cpuHistory = new HashMap<>();
    private final Map<String, Deque<Long>> memoryHistory = new HashMap<>();
    private Registration pollRegistration;

    public ResourceDetailDialog(ResourceService resources, MetricsService metrics, RbacAccessService rbac,
        Async async, String context, String kind, String namespace, String name, Runnable onApplied)
    {
        this.resources = resources;
        this.metrics = metrics;
        this.rbac = rbac;
        this.async = async;
        this.context = context;
        this.kind = kind;
        this.namespace = namespace;
        this.name = name;
        this.onApplied = onApplied;
        this.hasMetrics = "pods".equals(kind) || "nodes".equals(kind);
        this.hasAccess = "serviceaccounts".equals(kind);

        setHeaderTitle(name);
        setWidth("70rem");
        setHeight("40rem");
        setModal(true);
        setDraggable(true);
        setResizable(true);

        Tab detailsTab = new Tab("Details");
        Tab yamlTab = new Tab("YAML");
        Tab metricsTab = hasMetrics ? new Tab("Metrics") : null;
        Tab accessTab = hasAccess ? new Tab("Access") : null;
        List<Tab> tabList = new ArrayList<>(List.of(detailsTab, yamlTab));
        if (hasMetrics)
        {
            tabList.add(metricsTab);
        }
        if (hasAccess)
        {
            tabList.add(accessTab);
        }
        Tabs tabs = new Tabs(tabList.toArray(new Tab[0]));

        detailsPanel.setWidthFull();
        yamlPanel.setWidthFull();
        yamlPanel.setVisible(false);
        metricsPanel.setWidthFull();
        metricsPanel.setVisible(false);
        accessPanel.setWidthFull();
        accessPanel.setVisible(false);

        tabs.addSelectedChangeListener(e -> {
            detailsPanel.setVisible(tabs.getSelectedTab() == detailsTab);
            yamlPanel.setVisible(tabs.getSelectedTab() == yamlTab);
            if (hasMetrics)
            {
                metricsPanel.setVisible(tabs.getSelectedTab() == metricsTab);
            }
            if (hasAccess)
            {
                accessPanel.setVisible(tabs.getSelectedTab() == accessTab);
            }
        });

        VerticalLayout content = new VerticalLayout(tabs, detailsPanel, yamlPanel);
        if (hasMetrics)
        {
            content.add(metricsPanel);
        }
        if (hasAccess)
        {
            content.add(accessPanel);
        }
        content.setSizeFull();
        content.setPadding(false);
        add(content);

        loadDetails();
        buildYamlPanel();
        if (hasMetrics)
        {
            refreshMetrics();
        }
        if (hasAccess)
        {
            loadAccessPanel();
        }

        Button close = new Button("Close", e -> close());
        getFooter().add(close);
    }

    private void loadAccessPanel()
    {
        accessPanel.removeAll();
        Div loading = new Div();
        loading.setText("Computing effective access (API discovery + SubjectAccessReview per resource/verb -- can take a few seconds)...");
        loading.addClassName("k8sui-empty");
        accessPanel.add(loading);

        UI ui = UI.getCurrent();
        async.run(ui,
            () -> rbac.effectiveAccess(context, namespace, name),
            entries -> renderAccessPanel(entries),
            error -> {
                accessPanel.removeAll();
                accessPanel.add(new Paragraph("Could not compute effective access: " + error.getMessage()));
            });
    }

    private void renderAccessPanel(List<AccessEntry> entries)
    {
        accessPanel.removeAll();

        Grid<AccessEntry> accessGrid = new Grid<>();
        ListDataProvider<AccessEntry> accessData = new ListDataProvider<>(new ArrayList<>(entries));
        accessGrid.setDataProvider(accessData);
        accessGrid.addColumn(AccessEntry::resource).setHeader("Resource").setAutoWidth(true).setFlexGrow(1)
            .setSortable(true);
        accessGrid.addColumn(e -> e.namespaced() ? "Yes" : "No").setHeader("Namespaced").setAutoWidth(true)
            .setSortable(true);
        accessGrid.addColumn(e -> String.join(", ", e.allowedVerbs())).setHeader("Allowed Verbs").setAutoWidth(true)
            .setFlexGrow(2).setSortable(true);
        accessGrid.setWidthFull();
        accessGrid.setHeight("26rem");

        TextField search = new TextField();
        search.setPlaceholder("Filter by resource or verb...");
        search.addClassName("k8sui-search");
        search.setValueChangeMode(ValueChangeMode.EAGER);
        search.addValueChangeListener(e -> {
            String needle = e.getValue() == null ? "" : e.getValue().toLowerCase(Locale.ROOT);
            accessData.setFilter(entry -> entry.resource().toLowerCase(Locale.ROOT).contains(needle)
                || entry.allowedVerbs().stream().anyMatch(v -> v.toLowerCase(Locale.ROOT).contains(needle)));
        });

        VerticalLayout layout = new VerticalLayout(search, accessGrid);
        layout.setPadding(false);
        accessPanel.add(layout);
    }

    /** Piggybacks on the SAME per-UI poll mechanism ResourceListView already drives -- only registers/removes its own listener, never touches the shared interval itself. */
    @Override
    protected void onAttach(AttachEvent attachEvent)
    {
        if (hasMetrics)
        {
            pollRegistration = attachEvent.getUI().addPollListener(e -> refreshMetrics());
        }
    }

    @Override
    protected void onDetach(DetachEvent detachEvent)
    {
        if (pollRegistration != null)
        {
            pollRegistration.remove();
            pollRegistration = null;
        }
    }

    private void refreshMetrics()
    {
        UI ui = UI.getCurrent();
        if ("nodes".equals(kind))
        {
            async.run(ui,
                () -> metrics.nodeMetrics(context, name),
                m -> {
                    if (m != null)
                    {
                        appendSample(cpuHistory, "node", m.cpuMillicores());
                        appendSample(memoryHistory, "node", m.memoryBytes());
                    }
                    renderMetricsPanel();
                },
                error -> renderMetricsPanel());
        }
        else
        {
            async.run(ui,
                () -> metrics.podMetrics(context, namespace, name),
                metricsList -> {
                    metricsList.forEach(m -> {
                        appendSample(cpuHistory, m.container(), m.cpuMillicores());
                        appendSample(memoryHistory, m.container(), m.memoryBytes());
                    });
                    renderMetricsPanel();
                },
                error -> renderMetricsPanel());
        }
    }

    private void renderMetricsPanel()
    {
        metricsPanel.removeAll();
        if (cpuHistory.isEmpty())
        {
            Paragraph empty = new Paragraph("No metrics available (metrics-server not reachable, or no data yet).");
            empty.addClassName("k8sui-empty");
            metricsPanel.add(empty);
            return;
        }
        VerticalLayout rows = new VerticalLayout();
        rows.setPadding(false);
        boolean labelPerRow = "pods".equals(kind) && cpuHistory.size() > 1;
        for (String key : cpuHistory.keySet())
        {
            if (labelPerRow)
            {
                rows.add(section(key));
            }
            HorizontalLayout charts = new HorizontalLayout();
            charts.setWidthFull();
            charts.add(bigMetricChart("CPU", cpuHistory.get(key), "#22d3ee", Units::cpu));
            charts.add(bigMetricChart("Memory", memoryHistory.get(key), "#a78bfa", Units::bytes));
            rows.add(charts);
        }
        metricsPanel.add(rows);
    }

    private static Component bigMetricChart(String label, Deque<Long> samples, String color,
        java.util.function.LongFunction<String> format)
    {
        VerticalLayout box = new VerticalLayout();
        box.setPadding(false);
        box.setSpacing(false);
        box.setWidthFull();
        Span title = new Span(label);
        title.getStyle().set("color", "var(--lumo-secondary-text-color)").set("font-size", "0.85rem");
        Span value = new Span(samples == null || samples.isEmpty() ? "N/A" : format.apply(samples.peekLast()));
        value.getStyle().set("font-size", "1.4rem").set("font-weight", "700").set("display", "block");
        Component chart = Sparkline.build(samples == null ? List.of() : new ArrayList<>(samples), color, 300, 80,
            true);
        box.add(title, value, chart);
        return box;
    }

    private static void appendSample(Map<String, Deque<Long>> history, String key, long value)
    {
        Deque<Long> samples = history.computeIfAbsent(key, k -> new ArrayDeque<>());
        samples.addLast(value);
        while (samples.size() > 15)
        {
            samples.removeFirst();
        }
    }

    private void loadDetails()
    {
        detailsPanel.removeAll();
        Div loading = new Div();
        loading.setText("Loading...");
        loading.addClassName("k8sui-empty");
        detailsPanel.add(loading);

        UI ui = UI.getCurrent();
        async.run(ui,
            () -> resources.get(context, kind, namespace, name),
            this::renderDetails,
            error -> {
                detailsPanel.removeAll();
                detailsPanel.add(new Paragraph("Could not load details: " + error.getMessage()));
            });
    }

    private void renderDetails(JsonNode item)
    {
        detailsPanel.removeAll();
        JsonNode metadata = item.path("metadata");

        VerticalLayout facts = new VerticalLayout();
        facts.setPadding(false);
        facts.add(fact("Name", metadata.path("name").asText("")));
        if (ResourceKind.namespaced(kind))
        {
            facts.add(fact("Namespace", metadata.path("namespace").asText("")));
        }
        facts.add(fact("Created", metadata.path("creationTimestamp").asText("") + " ("
            + AgeFormatter.age(metadata.path("creationTimestamp").asText("")) + " ago)"));

        facts.add(section("Labels"));
        facts.add(chipRow(metadata.path("labels")));

        facts.add(section("Annotations"));
        facts.add(keyValueList(metadata.path("annotations")));

        JsonNode ownerRefs = metadata.path("ownerReferences");
        if (ownerRefs.isArray() && !ownerRefs.isEmpty())
        {
            facts.add(section("Owner References"));
            for (JsonNode ref : ownerRefs)
            {
                facts.add(new Paragraph(ref.path("kind").asText("") + " / " + ref.path("name").asText("")));
            }
        }

        detailsPanel.add(facts);
    }

    private void buildYamlPanel()
    {
        yamlPanel.removeAll();
        if ("secrets".equals(kind))
        {
            Button reveal = new Button("Reveal YAML (contains secret values)", e -> {
                yamlPanel.removeAll();
                loadYamlEditor();
            });
            reveal.addThemeVariants(ButtonVariant.LUMO_ERROR);
            yamlPanel.add(reveal);
            return;
        }
        loadYamlEditor();
    }

    private void loadYamlEditor()
    {
        yamlPanel.removeAll();
        Div loading = new Div();
        loading.setText("Loading...");
        loading.addClassName("k8sui-empty");
        yamlPanel.add(loading);

        UI ui = UI.getCurrent();
        async.run(ui,
            () -> resources.getYaml(context, kind, namespace, name),
            this::renderYamlEditor,
            error -> {
                yamlPanel.removeAll();
                Notification.show("Could not load YAML: " + error.getMessage());
            });
    }

    private void renderYamlEditor(String yaml)
    {
        yamlPanel.removeAll();
        TextArea editor = new TextArea();
        editor.setWidthFull();
        editor.setHeight("22rem");
        editor.getStyle().set("font-family", "monospace");
        editor.setValue(yaml);

        Button apply = new Button("Apply", e -> {
            UI ui = UI.getCurrent();
            String yamlText = editor.getValue();
            async.run(ui,
                () -> {
                    resources.applyYaml(context, ResourceKind.namespaced(kind) ? namespace : null, yamlText);
                    return null;
                },
                ignored -> {
                    Notification success = Notification.show("Applied.");
                    success.addThemeVariants(NotificationVariant.LUMO_SUCCESS);
                    if (onApplied != null)
                    {
                        onApplied.run();
                    }
                    loadDetails();
                },
                error -> {
                    Notification errorNotification = Notification.show("Apply failed: " + error.getMessage(), 8000,
                        Notification.Position.MIDDLE);
                    errorNotification.addThemeVariants(NotificationVariant.LUMO_ERROR);
                });
        });
        apply.addThemeVariants(ButtonVariant.LUMO_PRIMARY);

        VerticalLayout layout = new VerticalLayout(editor, apply);
        layout.setPadding(false);
        yamlPanel.add(layout);
    }

    private static Component section(String title)
    {
        Span span = new Span(title);
        span.getStyle().set("font-weight", "700").set("margin-top", "0.75rem").set("display", "block");
        return span;
    }

    private static Component fact(String label, String value)
    {
        Div row = new Div();
        Span labelSpan = new Span(label + ": ");
        labelSpan.getStyle().set("color", "var(--lumo-secondary-text-color)");
        Span valueSpan = new Span(value);
        valueSpan.getStyle().set("font-weight", "600");
        row.add(labelSpan, valueSpan);
        return row;
    }

    private static Component chipRow(JsonNode labels)
    {
        HorizontalLayout row = new HorizontalLayout();
        row.getStyle().set("flex-wrap", "wrap").set("gap", "0.35rem");
        Iterator<Map.Entry<String, JsonNode>> fields = labels.fields();
        boolean any = false;
        while (fields.hasNext())
        {
            any = true;
            Map.Entry<String, JsonNode> entry = fields.next();
            Span chip = new Span(entry.getKey() + "=" + entry.getValue().asText(""));
            chip.addClassName("k8sui-status-pill");
            row.add(chip);
        }
        if (!any)
        {
            Paragraph empty = new Paragraph("-");
            empty.addClassName("k8sui-empty");
            return empty;
        }
        return row;
    }

    private static Component keyValueList(JsonNode map)
    {
        VerticalLayout list = new VerticalLayout();
        list.setPadding(false);
        list.setSpacing(false);
        Iterator<Map.Entry<String, JsonNode>> fields = map.fields();
        boolean any = false;
        while (fields.hasNext())
        {
            any = true;
            Map.Entry<String, JsonNode> entry = fields.next();
            list.add(fact(entry.getKey(), entry.getValue().asText("")));
        }
        if (!any)
        {
            Paragraph empty = new Paragraph("-");
            empty.addClassName("k8sui-empty");
            list.add(empty);
        }
        return list;
    }
}
