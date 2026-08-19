package de.subnix.ui;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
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

    public PodExecDialog(PodExecService execService, String context, String namespace, String pod,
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

        UI ui = UI.getCurrent();
        session = execService.start(context, namespace, pod, initialContainer, "/bin/sh",
            data -> ui.access(() -> terminal.write(data)));
        terminal.setOnInput(session::write);

        Button close = new Button("Close", e -> close());
        getFooter().add(close);

        addOpenedChangeListener(e -> {
            if (!e.isOpened() && session != null)
            {
                session.close();
            }
        });
    }
}
