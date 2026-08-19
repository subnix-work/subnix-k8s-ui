package de.subnix.ui;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Tag;
import com.vaadin.flow.component.dependency.JsModule;
import com.vaadin.flow.component.dependency.NpmPackage;
import java.util.function.Consumer;

/**
 * Vaadin wrapper around k8sui-terminal.ts (xterm.js). write(data) pushes
 * output; onInput's callback receives keystrokes forwarded from the
 * client's terminal-input CustomEvent.
 */
@Tag("k8sui-terminal")
@JsModule("./k8sui-terminal.ts")
@NpmPackage(value = "@xterm/xterm", version = "5.5.0")
@NpmPackage(value = "@xterm/addon-fit", version = "0.10.0")
public class TerminalComponent extends Component
{
    private Consumer<String> onInput;

    public TerminalComponent()
    {
        getElement().addEventListener("terminal-input", event -> {
            if (onInput != null)
            {
                String data = event.getEventData().get("event.detail.data").asText();
                onInput.accept(data);
            }
        }).addEventData("event.detail.data");
    }

    public void setOnInput(Consumer<String> handler)
    {
        this.onInput = handler;
    }

    public void write(String data)
    {
        getElement().callJsFunction("write", data);
    }
}
