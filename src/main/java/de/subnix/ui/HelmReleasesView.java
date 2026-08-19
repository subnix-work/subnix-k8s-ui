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
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.data.provider.ListDataProvider;
import com.vaadin.flow.router.Route;
import de.subnix.resource.HelmService;
import de.subnix.session.ContextFilter;
import de.subnix.session.NamespaceFilter;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Helm release management: list/status/values/uninstall via HelmService
 * (the `helm` CLI, the one deliberate subprocess exception in this port).
 * Same view shape/poll pattern as ResourceListView, honoring the shared
 * NamespaceFilter, poll refresh routed through Async.
 */
@Route(value = "helm", layout = MainLayout.class)
public class HelmReleasesView extends VerticalLayout
{
    private static final int POLL_INTERVAL_MS = 5000;
    private static final String ALL_STATUSES = "All statuses";

    private final HelmService helm;
    private final NamespaceFilter namespaceFilter;
    private final ContextFilter contextFilter;
    private final Async async;
    private final Grid<JsonNode> grid = new Grid<>();
    private final ListDataProvider<JsonNode> dataProvider = new ListDataProvider<>(new ArrayList<>());
    private final ComboBox<String> statusFilter = new ComboBox<>();

    @Inject
    public HelmReleasesView(HelmService helm, NamespaceFilter namespaceFilter, ContextFilter contextFilter,
        Async async)
    {
        this.helm = helm;
        this.namespaceFilter = namespaceFilter;
        this.contextFilter = contextFilter;
        this.async = async;

        addClassName("k8sui-shell");
        setWidthFull();
        add(new PageHeader("Helm Releases",
            namespaceFilter.isAllNamespaces() ? "all namespaces" : "namespace: " + namespaceFilter.getNamespace()));

        statusFilter.setItems(ALL_STATUSES);
        statusFilter.setValue(ALL_STATUSES);
        statusFilter.setWidth("12rem");
        statusFilter.addValueChangeListener(e -> applyFilters());
        HorizontalLayout controls = new HorizontalLayout(statusFilter);
        controls.getStyle().set("gap", "0.75rem").set("flex-wrap", "wrap");

        buildColumns();
        grid.addClassName("k8sui-surface");
        grid.setDataProvider(dataProvider);
        grid.setWidthFull();
        grid.setHeight("72vh");
        grid.addItemClickListener(e -> openDetail(e.getItem()));

        VerticalLayout gridWrap = new VerticalLayout(controls, grid);
        gridWrap.setPadding(false);
        gridWrap.setSpacing(true);
        add(gridWrap);
        loadData();
    }

    private void buildColumns()
    {
        grid.addColumn(item -> item.path("name").asText("")).setHeader("Name").setAutoWidth(true).setFlexGrow(1)
            .setSortable(true);
        grid.addColumn(item -> item.path("namespace").asText("")).setHeader("Namespace").setAutoWidth(true)
            .setSortable(true);
        grid.addColumn(item -> item.path("revision").asText("")).setHeader("Revision").setAutoWidth(true)
            .setSortable(true);
        grid.addColumn(item -> item.path("chart").asText("")).setHeader("Chart").setAutoWidth(true).setFlexGrow(1)
            .setSortable(true);
        grid.addColumn(item -> item.path("app_version").asText("")).setHeader("App Version").setAutoWidth(true)
            .setSortable(true);
        grid.addComponentColumn(item -> {
            String status = item.path("status").asText("");
            Span pill = new Span(status);
            pill.addClassName("k8sui-status-pill");
            pill.addClassName(statusCssClass(status));
            return pill;
        }).setHeader("Status").setAutoWidth(true)
            .setComparator(Comparator.comparing(item -> item.path("status").asText("")))
            .setSortable(true);
        grid.addColumn(item -> item.path("updated").asText("")).setHeader("Updated").setAutoWidth(true)
            .setSortable(true);
    }

    private static String statusCssClass(String status)
    {
        return switch (status)
        {
            case "deployed" -> "status-good";
            case "failed" -> "status-critical";
            case "uninstalling", "pending-install", "pending-upgrade", "pending-rollback" -> "status-warning";
            default -> "status-serious";
        };
    }

    private void loadData()
    {
        UI ui = UI.getCurrent();
        String context = contextFilter.getContext();
        String namespace = namespaceFilter.isAllNamespaces() ? null : namespaceFilter.getNamespace();

        async.run(ui,
            () -> helm.releases(context, namespace),
            result -> {
                List<JsonNode> items = new ArrayList<>();
                result.forEach(items::add);

                Set<String> statuses = new LinkedHashSet<>();
                statuses.add(ALL_STATUSES);
                for (JsonNode item : items)
                {
                    statuses.add(item.path("status").asText(""));
                }
                String currentStatus = statusFilter.getValue();
                statusFilter.setItems(statuses);
                statusFilter.setValue(statuses.contains(currentStatus) ? currentStatus : ALL_STATUSES);

                dataProvider.getItems().clear();
                dataProvider.getItems().addAll(items);
                applyFilters();
            },
            error -> Notification.show("Could not load Helm releases: " + error.getMessage()));
    }

    private void applyFilters()
    {
        String status = statusFilter.getValue();
        dataProvider.setFilter(item ->
            status == null || ALL_STATUSES.equals(status) || status.equals(item.path("status").asText("")));
    }

    private void openDetail(JsonNode release)
    {
        String name = release.path("name").asText("");
        String namespace = release.path("namespace").asText("");
        String context = contextFilter.getContext();

        Dialog dialog = new Dialog();
        dialog.setHeaderTitle(name);
        dialog.setWidth("60rem");
        dialog.setModal(true);
        dialog.setDraggable(true);
        dialog.setResizable(true);

        VerticalLayout facts = new VerticalLayout();
        facts.setPadding(false);
        facts.add(fact("Namespace", namespace));
        facts.add(fact("Revision", release.path("revision").asText("")));
        facts.add(fact("Chart", release.path("chart").asText("")));
        facts.add(fact("App Version", release.path("app_version").asText("")));
        facts.add(fact("Status", release.path("status").asText("")));
        facts.add(fact("Updated", release.path("updated").asText("")));

        Div valuesPanel = new Div();
        Button reveal = new Button("Reveal values (may contain secrets)", e -> {
            valuesPanel.removeAll();
            UI ui = UI.getCurrent();
            async.run(ui,
                () -> helm.values(context, namespace, name),
                values -> {
                    TextArea editor = new TextArea();
                    editor.setWidthFull();
                    editor.setHeight("18rem");
                    editor.setReadOnly(true);
                    editor.getStyle().set("font-family", "monospace");
                    editor.setValue(values);
                    valuesPanel.add(editor);
                },
                error -> Notification.show("Could not load values: " + error.getMessage()));
        });
        reveal.addThemeVariants(ButtonVariant.LUMO_ERROR, ButtonVariant.LUMO_SMALL);

        VerticalLayout content = new VerticalLayout(facts, reveal, valuesPanel);
        content.setPadding(false);
        dialog.add(content);

        Button uninstall = new Button("Uninstall", e -> {
            ConfirmDialog confirm = new ConfirmDialog();
            confirm.setHeader("Uninstall " + name + "?");
            confirm.setText(
                "Removes every resource this Helm release owns in namespace " + namespace + ". This cannot be undone.");
            confirm.setCancelable(true);
            confirm.setConfirmText("Uninstall");
            confirm.setConfirmButtonTheme("error primary");
            confirm.addConfirmListener(ev -> {
                UI ui = UI.getCurrent();
                async.run(ui,
                    () -> {
                        helm.uninstall(context, namespace, name);
                        return null;
                    },
                    ignored -> {
                        Notification success = Notification.show("Uninstalled " + name + ".");
                        success.addThemeVariants(NotificationVariant.LUMO_SUCCESS);
                        dialog.close();
                        loadData();
                    },
                    error -> {
                        Notification errorNotification = Notification.show(
                            "Uninstall failed: " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                        errorNotification.addThemeVariants(NotificationVariant.LUMO_ERROR);
                    });
            });
            confirm.open();
        });
        uninstall.addThemeVariants(ButtonVariant.LUMO_ERROR);

        Button close = new Button("Close", e -> dialog.close());
        dialog.getFooter().add(uninstall, close);
        dialog.open();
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
