package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import de.subnix.logs.LogSession;
import de.subnix.logs.PodLogService;
import java.util.List;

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
    private final PodLogService logService;
    private final String context;
    private final String namespace;
    private final String pod;

    private LogSession session;
    private volatile boolean following = true;
    private boolean formatted = true;
    private String currentContainer;

    public PodLogsDialog(PodLogService logService, String context, String namespace, String pod,
        List<String> containers)
    {
        this.logService = logService;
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

        Button formatToggle = new Button("Raw");
        formatToggle.addClickListener(e -> {
            formatted = !formatted;
            formatToggle.setText(formatted ? "Raw" : "Formatted");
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
            if (!e.isOpened() && session != null)
            {
                session.close();
            }
        });
    }

    private void restart(Div transcript)
    {
        transcript.removeAll();
        start(transcript);
    }

    private void start(Div transcript)
    {
        if (session != null)
        {
            session.close();
        }
        UI ui = UI.getCurrent();
        session = logService.start(context, namespace, pod, currentContainer, formatted, line -> {
            if (!following)
            {
                return;
            }
            ui.access(() -> {
                var lineEl = new com.vaadin.flow.component.html.Paragraph(line);
                lineEl.getStyle().set("margin", "0");
                transcript.add(lineEl);
                transcript.getElement().executeJs("this.scrollTop = this.scrollHeight");
            });
        });
    }
}
