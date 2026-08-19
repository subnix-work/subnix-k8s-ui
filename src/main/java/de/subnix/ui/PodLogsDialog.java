package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import de.subnix.logs.LogSession;
import de.subnix.logs.PodLogService;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live pod log tail: PodLogService's native watchLog() stream, pushed
 * directly into a scrollable monospace transcript via UI.access(...) --
 * no WebSocket client layer, no wire protocol, no cursor tracking, unlike
 * the predecessor's PodLogsClient (that whole layer existed only because
 * its backend was a separate process reachable solely over its own
 * WebSocket; here the stream is produced in-process). Container selector
 * shown only for multi-container pods; Follow/Pause gates whether
 * incoming lines get rendered (the underlying stream keeps running either
 * way -- simplest correct behavior for a short-lived debug dialog);
 * Raw/Formatted restarts the stream fresh (new 100-line backlog +
 * continued tail) since formatting must apply to the backlog too.
 */
public class PodLogsDialog extends Dialog
{
    /** Matches PodLogService.formatLine()'s "[timestamp] LEVEL: message" shape -- raw/unparseable lines just render as plain text. */
    private static final Pattern FORMATTED_LINE = Pattern.compile("^\\[(?<ts>[^]]*)]\\s(?<level>[A-Za-z]+):\\s(?<msg>.*)$");

    private final PodLogService logService;
    private final Async async;
    private final String context;
    private final String namespace;
    private final String pod;

    private LogSession session;
    private volatile boolean following = true;
    private volatile boolean closed = false;
    private boolean formatted = true;
    private String currentContainer;

    public PodLogsDialog(PodLogService logService, Async async, String context, String namespace, String pod,
        List<String> containers)
    {
        this.logService = logService;
        this.async = async;
        this.context = context;
        this.namespace = namespace;
        this.pod = pod;

        setHeaderTitle("Logs: " + pod);
        setWidth("70rem");
        setHeight("40rem");
        setModal(true);
        setDraggable(true);
        setResizable(true);

        Div transcript = new Div();
        transcript.addClassName("k8sui-log-panel");
        transcript.setWidthFull();
        transcript.setHeight("28rem");

        Button followToggle = new Button("Pause");
        followToggle.addClickListener(e -> {
            following = !following;
            followToggle.setText(following ? "Pause" : "Resume");
        });

        Checkbox formatToggle = new Checkbox("Formatted (JSON → readable)", formatted);
        formatToggle.addValueChangeListener(e -> {
            formatted = e.getValue();
            restart(transcript);
        });

        HorizontalLayout toolbar = new HorizontalLayout(followToggle, formatToggle);
        toolbar.getStyle().set("gap", "0.5rem").set("align-items", "center");

        currentContainer = containers.isEmpty() ? "" : containers.get(0);
        if (containers.size() > 1)
        {
            ComboBox<String> containerSelect = new ComboBox<>("Container");
            containerSelect.setItems(containers);
            containerSelect.setValue(currentContainer);
            containerSelect.setAllowCustomValue(false);
            containerSelect.addValueChangeListener(e -> {
                if (e.getValue() != null)
                {
                    currentContainer = e.getValue();
                    restart(transcript);
                }
            });
            toolbar.add(containerSelect);
        }

        VerticalLayout content = new VerticalLayout(toolbar, transcript);
        content.setSizeFull();
        content.setPadding(false);
        add(content);

        start(transcript);

        Button close = new Button("Close", e -> close());
        getFooter().add(close);

        addOpenedChangeListener(e -> {
            if (!e.isOpened())
            {
                closed = true;
                if (session != null)
                {
                    session.close();
                }
            }
        });
    }

    private void restart(Div transcript)
    {
        transcript.removeAll();
        start(transcript);
    }

    /**
     * watchLog() establishes the log stream's HTTP/socket connection to the API server -- with @Push
     * active app-wide, this dialog's constructor and its Follow/Formatted/container listeners all run
     * on the push channel, so that connection setup must not run inline (see MainLayout/OverviewView's
     * Async fix for the same root cause). If the dialog gets closed before the async start() finishes,
     * the freshly-opened session is closed immediately instead of being assigned, so it isn't leaked.
     */
    private void start(Div transcript)
    {
        if (session != null)
        {
            session.close();
            session = null;
        }
        UI ui = UI.getCurrent();
        async.run(ui,
            () -> logService.start(context, namespace, pod, currentContainer, formatted, line -> {
                if (!following)
                {
                    return;
                }
                ui.access(() -> {
                    transcript.add(renderLine(line));
                    transcript.getElement().executeJs("this.scrollTop = this.scrollHeight");
                });
            }),
            newSession -> {
                if (closed)
                {
                    newSession.close();
                }
                else
                {
                    session = newSession;
                }
            },
            error -> {
                Notification n = Notification.show(
                    "Could not start log stream: " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                n.addThemeVariants(NotificationVariant.LUMO_ERROR);
            });
    }

    /** Colors "[ts] LEVEL: msg" formatted lines by level; anything else (raw mode, unparseable) renders as plain text. */
    private Div renderLine(String line)
    {
        Div lineEl = new Div();
        lineEl.getStyle().set("margin", "0");

        Matcher matcher = formatted ? FORMATTED_LINE.matcher(line) : null;
        if (matcher != null && matcher.matches())
        {
            Span timestamp = new Span("[" + matcher.group("ts") + "] ");
            timestamp.getStyle().set("color", "var(--lumo-secondary-text-color)");

            Span level = new Span(matcher.group("level") + ": ");
            level.getStyle().set("color", levelColor(matcher.group("level"))).set("font-weight", "600");

            Span message = new Span(matcher.group("msg"));

            lineEl.add(timestamp, level, message);
        }
        else
        {
            lineEl.setText(line);
        }
        return lineEl;
    }

    private static String levelColor(String level)
    {
        return switch (level.toUpperCase(Locale.ROOT))
        {
            case "ERROR", "FATAL", "CRITICAL" -> "#f87171";
            case "WARN", "WARNING" -> "#fbbf24";
            case "INFO" -> "#34d399";
            case "DEBUG" -> "#60a5fa";
            case "TRACE" -> "#a78bfa";
            default -> "var(--lumo-body-text-color)";
        };
    }
}
