package de.subnix.ui;

import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.html.Paragraph;

/** Shared page header (gradient title + terminal-style subtitle line). */
public class PageHeader extends Div
{
    public PageHeader(String title, String subtitle)
    {
        addClassName("k8sui-header");

        H1 heading = new H1(title);
        heading.addClassName("k8sui-title");

        Paragraph sub = new Paragraph(subtitle);
        sub.addClassName("k8sui-subtitle");

        add(heading, sub);
    }
}
