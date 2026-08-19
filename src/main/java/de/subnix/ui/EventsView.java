package de.subnix.ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.provider.ListDataProvider;
import com.vaadin.flow.data.value.ValueChangeMode;
import com.vaadin.flow.router.Route;
import de.subnix.resource.EventsService;
import de.subnix.session.ContextFilter;
import de.subnix.session.NamespaceFilter;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Cluster events (EventsService, Phase 2) -- sorted by lastTimestamp
 * already. Honors the same navbar NamespaceFilter every ResourceListView
 * uses, plus its own Type (Normal/Warning) and involvedObject.kind
 * filters, a free-text search over reason/message, and 5s auto-refresh
 * routed through Async (same reasoning as ResourceListView).
 */
@Route(value = "events", layout = MainLayout.class)
public class EventsView extends VerticalLayout
{
    private static final int POLL_INTERVAL_MS = 5000;
    private static final String ALL_KINDS = "All kinds";
    private static final String ALL_TYPES = "All types";

    private final EventsService events;
    private final NamespaceFilter namespaceFilter;
    private final ContextFilter contextFilter;
    private final Async async;

    private final Grid<JsonNode> grid = new Grid<>();
    private final ListDataProvider<JsonNode> dataProvider = new ListDataProvider<>(new ArrayList<>());
    private final ComboBox<String> typeFilter = new ComboBox<>();
    private final ComboBox<String> kindFilter = new ComboBox<>();
    private String searchText = "";

    @Inject
    public EventsView(EventsService events, NamespaceFilter namespaceFilter, ContextFilter contextFilter, Async async)
    {
        this.events = events;
        this.namespaceFilter = namespaceFilter;
        this.contextFilter = contextFilter;
        this.async = async;

        addClassName("k8sui-shell");
        setWidthFull();
        add(new PageHeader("Events",
            namespaceFilter.isAllNamespaces() ? "all namespaces" : "namespace: " + namespaceFilter.getNamespace()));

        TextField search = new TextField();
        search.setPlaceholder("Filter by reason or message...");
        search.addClassName("k8sui-search");
        search.setWidth("18rem");
        search.setValueChangeMode(ValueChangeMode.EAGER);
        search.addValueChangeListener(e -> {
            searchText = e.getValue() == null ? "" : e.getValue().toLowerCase(Locale.ROOT);
            applyFilters();
        });

        typeFilter.setItems(ALL_TYPES, "Normal", "Warning");
        typeFilter.setValue(ALL_TYPES);
        typeFilter.setWidth("10rem");
        typeFilter.addValueChangeListener(e -> applyFilters());

        kindFilter.setItems(ALL_KINDS);
        kindFilter.setValue(ALL_KINDS);
        kindFilter.setWidth("12rem");
        kindFilter.addValueChangeListener(e -> applyFilters());

        HorizontalLayout controls = new HorizontalLayout(search, typeFilter, kindFilter);
        controls.getStyle().set("gap", "0.75rem").set("flex-wrap", "wrap");

        buildColumns();
        grid.addClassName("k8sui-surface");
        grid.setDataProvider(dataProvider);
        grid.setWidthFull();
        grid.setHeight("72vh");

        VerticalLayout gridWrap = new VerticalLayout(controls, grid);
        gridWrap.setPadding(false);
        gridWrap.setSpacing(true);
        add(gridWrap);

        loadData();
    }

    private void buildColumns()
    {
        grid.addComponentColumn(item -> {
            String type = item.path("type").asText("Normal");
            Span pill = new Span(type);
            pill.addClassName("k8sui-status-pill");
            pill.addClassName("Warning".equals(type) ? "status-warning" : "status-good");
            return pill;
        }).setHeader("Type").setAutoWidth(true).setFlexGrow(0)
            .setComparator(Comparator.comparing(item -> item.path("type").asText("Normal")))
            .setSortable(true);

        grid.addColumn(item -> item.path("reason").asText("")).setHeader("Reason").setAutoWidth(true)
            .setSortable(true);
        grid.addColumn(item -> item.path("involvedObject").path("kind").asText("") + "/"
            + item.path("involvedObject").path("name").asText("")).setHeader("Object").setAutoWidth(true)
            .setFlexGrow(1).setSortable(true);
        grid.addColumn(item -> item.path("metadata").path("namespace").asText("")).setHeader("Namespace")
            .setAutoWidth(true).setSortable(true);
        grid.addColumn(item -> item.path("message").asText("")).setHeader("Message").setAutoWidth(true)
            .setFlexGrow(2).setSortable(true);
        grid.addColumn(item -> item.path("count").asInt(1)).setHeader("Count").setAutoWidth(true).setFlexGrow(0)
            .setSortable(true);
        // Sorted on the raw lastTimestamp/eventTime (not the formatted "5d" text) -- see
        // ResourceListView's Age column for why a raw ISO-8601 comparator is enough.
        grid.addColumn(item -> {
            String ts = item.path("lastTimestamp").asText("");
            if (ts.isBlank())
            {
                ts = item.path("eventTime").asText("");
            }
            return AgeFormatter.age(ts);
        }).setHeader("Age").setAutoWidth(true).setFlexGrow(0)
            .setComparator(Comparator.comparing(EventsView::rawTimestamp))
            .setSortable(true);
    }

    private static String rawTimestamp(JsonNode item)
    {
        String ts = item.path("lastTimestamp").asText("");
        return ts.isBlank() ? item.path("eventTime").asText("") : ts;
    }

    private void loadData()
    {
        UI ui = UI.getCurrent();
        String context = contextFilter.getContext();
        String namespace = namespaceFilter.isAllNamespaces() ? null : namespaceFilter.getNamespace();

        async.run(ui,
            () -> events.events(context, namespace),
            result -> {
                List<JsonNode> items = new ArrayList<>();
                result.path("items").forEach(items::add);

                Set<String> kinds = new LinkedHashSet<>();
                kinds.add(ALL_KINDS);
                for (JsonNode item : items)
                {
                    String k = item.path("involvedObject").path("kind").asText("");
                    if (!k.isBlank())
                    {
                        kinds.add(k);
                    }
                }
                String currentKind = kindFilter.getValue();
                kindFilter.setItems(kinds);
                kindFilter.setValue(kinds.contains(currentKind) ? currentKind : ALL_KINDS);

                dataProvider.getItems().clear();
                dataProvider.getItems().addAll(items);
                applyFilters();
            },
            error -> Notification.show("Could not load events: " + error.getMessage()));
    }

    private void applyFilters()
    {
        String type = typeFilter.getValue();
        String kind = kindFilter.getValue();
        dataProvider.setFilter(item -> {
            if (type != null && !ALL_TYPES.equals(type) && !type.equals(item.path("type").asText("")))
            {
                return false;
            }
            if (kind != null && !ALL_KINDS.equals(kind)
                && !kind.equals(item.path("involvedObject").path("kind").asText("")))
            {
                return false;
            }
            if (!searchText.isEmpty())
            {
                String haystack = (item.path("reason").asText("") + " " + item.path("message").asText(""))
                    .toLowerCase(Locale.ROOT);
                return haystack.contains(searchText);
            }
            return true;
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
