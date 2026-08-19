package de.subnix.ui;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.Span;
import java.util.List;
import java.util.Locale;

/**
 * A minimal inline SVG line chart built from a rolling in-memory sample
 * history (no chart library dependency). Used both as a tiny grid-row
 * sparkline (ResourceListView) and, at a larger size with a filled area
 * under the line, as the bigger per-resource chart in
 * ResourceDetailDialog's Metrics tab.
 */
final class Sparkline
{
    private Sparkline()
    {
    }

    static Component build(List<Long> values, String color, int width, int height, boolean filled)
    {
        if (values.isEmpty())
        {
            Span empty = new Span("N/A");
            empty.addClassName("k8sui-empty");
            return empty;
        }
        List<Long> plotted = values.size() == 1 ? List.of(values.get(0), values.get(0)) : values;
        long max = plotted.stream().mapToLong(Long::longValue).max().orElse(1);
        long min = plotted.stream().mapToLong(Long::longValue).min().orElse(0);
        double range = Math.max(max - min, 1e-9);

        int n = plotted.size();
        StringBuilder points = new StringBuilder();
        for (int i = 0; i < n; i++)
        {
            double x = (double) i / (n - 1) * width;
            double norm = (plotted.get(i) - min) / range;
            double y = height - (norm * (height - 3)) - 1.5;
            if (i > 0)
            {
                points.append(' ');
            }
            points.append(String.format(Locale.ROOT, "%.1f,%.1f", x, y));
        }

        StringBuilder svg = new StringBuilder();
        svg.append("<svg width=\"").append(width).append("\" height=\"").append(height)
            .append("\" viewBox=\"0 0 ").append(width).append(' ').append(height)
            .append("\" preserveAspectRatio=\"none\">");
        if (filled)
        {
            svg.append("<polyline points=\"0,").append(height).append(' ').append(points)
                .append(' ').append(width).append(',').append(height)
                .append("\" fill=\"").append(color).append("\" fill-opacity=\"0.12\" stroke=\"none\"/>");
        }
        svg.append("<polyline points=\"").append(points)
            .append("\" fill=\"none\" stroke=\"").append(color)
            .append("\" stroke-width=\"1.5\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>");
        svg.append("</svg>");

        // No Html component in this Vaadin version -- a plain Div +
        // executeJs("this.innerHTML = $0", ...) is the standard Vaadin
        // pattern for embedding raw markup a component doesn't cover.
        Div container = new Div();
        container.getStyle().set("display", "inline-block").set("line-height", "0");
        container.getElement().executeJs("this.innerHTML = $0", svg.toString());
        return container;
    }
}
