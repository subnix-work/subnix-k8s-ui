package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import de.subnix.logs.ExecSession;
import de.subnix.logs.PodExecService;
import java.util.List;

/**
 * Interactive terminal for a pod: TerminalComponent (xterm.js, unchanged
 * from the predecessor) driven directly by PodExecService -- no
 * PodExecClient WebSocket-client layer, no wire protocol. Defaults to
 * /bin/sh; no shell picker (switching mid-session isn't meaningful, would
 * need a fresh exec anyway).
 */
public class PodExecDialog extends Dialog
{
    private ExecSession session;
    private volatile boolean closed = false;

    public PodExecDialog(PodExecService execService, Async async, String context, String namespace, String pod,
        List<String> containers)
    {
        setHeaderTitle("Exec: " + pod);
        setWidth("70rem");
        setHeight("40rem");
        setModal(true);
        setDraggable(true);
        setResizable(true);

        TerminalComponent terminal = new TerminalComponent();
        terminal.getElement().getStyle().set("width", "100%").set("min-height", "0");

        String initialContainer = containers.isEmpty() ? "" : containers.get(0);
        HorizontalLayout toolbar = new HorizontalLayout();
        toolbar.getStyle().set("gap", "0.5rem").set("align-items", "center");
        if (containers.size() > 1)
        {
            ComboBox<String> containerLabel = new ComboBox<>("Container");
            containerLabel.setItems(containers);
            containerLabel.setValue(initialContainer);
            containerLabel.setReadOnly(true);
            toolbar.add(containerLabel);
        }

        VerticalLayout content = new VerticalLayout(toolbar, terminal);
        content.setSizeFull();
        content.setPadding(false);
        content.expand(terminal);
        add(content);

        // exec() opens the API server's exec WebSocket -- with @Push active app-wide, this constructor
        // runs on the push channel, so connection setup must not run inline (same fix as PodLogsDialog).
        // If the dialog gets closed before this finishes, the freshly-opened session is closed
        // immediately instead of being assigned, so it isn't leaked.
        UI ui = UI.getCurrent();
        async.run(ui,
            () -> execService.start(context, namespace, pod, initialContainer, "/bin/sh",
                data -> ui.access(() -> terminal.write(data))),
            newSession -> {
                if (closed)
                {
                    newSession.close();
                }
                else
                {
                    session = newSession;
                    terminal.setOnInput(newSession::write);
                }
            },
            error -> {
                Notification n = Notification.show(
                    "Could not start exec session: " + error.getMessage(), 8000, Notification.Position.MIDDLE);
                n.addThemeVariants(NotificationVariant.LUMO_ERROR);
            });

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
}
