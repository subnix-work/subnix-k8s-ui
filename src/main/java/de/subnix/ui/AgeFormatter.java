package de.subnix.ui;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/** Formats a Kubernetes metadata.creationTimestamp (ISO-8601 UTC) as a short relative age, e.g. "5m", "3h", "12d" -- the same compact form kubectl's own AGE column uses. */
public final class AgeFormatter
{
    private AgeFormatter()
    {
    }

    public static String age(String creationTimestamp)
    {
        if (creationTimestamp == null || creationTimestamp.isBlank())
        {
            return "-";
        }
        try
        {
            Duration d = Duration.between(Instant.parse(creationTimestamp), Instant.now());
            if (d.isNegative())
            {
                return "0s";
            }
            long days = d.toDays();
            if (days > 0)
            {
                return days + "d";
            }
            long hours = d.toHours();
            if (hours > 0)
            {
                return hours + "h";
            }
            long minutes = d.toMinutes();
            if (minutes > 0)
            {
                return minutes + "m";
            }
            return d.getSeconds() + "s";
        }
        catch (DateTimeParseException e)
        {
            return "-";
        }
    }
}
