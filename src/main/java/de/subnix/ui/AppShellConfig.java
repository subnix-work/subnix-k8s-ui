package de.subnix.ui;

import com.vaadin.flow.component.page.AppShellConfigurator;
import com.vaadin.flow.component.page.Push;
import com.vaadin.flow.theme.Theme;
import com.vaadin.flow.theme.lumo.Lumo;

/**
 * Wires the "subnix-k8s-ui" theme (1:1 copy of tinox-k8s-ui's dark Lumo
 * variant + glass/neon overrides) app-wide. @Push enables Vaadin server
 * push, needed from Phase 7/8 on for the native log-watch/exec streaming
 * views to push bytes into the UI as they arrive.
 */
@Theme(value = "subnix-k8s-ui", variant = Lumo.DARK)
@Push
public class AppShellConfig implements AppShellConfigurator
{
}
