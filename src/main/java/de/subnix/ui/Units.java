package de.subnix.ui;

import java.util.Locale;

/** Formats raw metric numbers (NodeMetricInfo/PodMetricInfo) back into kubectl's own human-readable quantity notation. */
final class Units
{
    private Units()
    {
    }

    static String cpu(long millicores)
    {
        return millicores + "m";
    }

    static String bytes(long value)
    {
        if (value >= 1024L * 1024 * 1024)
        {
            return String.format(Locale.ROOT, "%.1fGi", value / (1024.0 * 1024 * 1024));
        }
        if (value >= 1024L * 1024)
        {
            return String.format(Locale.ROOT, "%.0fMi", value / (1024.0 * 1024));
        }
        if (value >= 1024L)
        {
            return String.format(Locale.ROOT, "%.0fKi", value / 1024.0);
        }
        return value + "B";
    }
}
