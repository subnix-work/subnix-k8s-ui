package de.subnix.ui;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Per-kind status text + status-color class (see styles.css's
 * .k8sui-status-pill.status-* tokens) for the grid's Status column. Only
 * implemented for the kinds with an obvious, well-known status signal
 * (pods, deployments, nodes) -- everything else shows a plain "-" rather
 * than a fabricated status.
 */
public final class ResourceStatus
{
    public record StatusInfo(String text, String cssClass)
    {
    }

    private ResourceStatus()
    {
    }

    public static StatusInfo describe(String kind, JsonNode item)
    {
        return switch (kind)
        {
            case "pods" -> pod(item);
            case "deployments" -> deployment(item);
            case "nodes" -> node(item);
            default -> new StatusInfo("-", "");
        };
    }

    private static StatusInfo pod(JsonNode item)
    {
        String phase = item.path("status").path("phase").asText("");
        return switch (phase)
        {
            case "Running", "Succeeded" -> new StatusInfo(phase, "status-good");
            case "Pending" -> new StatusInfo(phase, "status-warning");
            case "Failed" -> new StatusInfo(phase, "status-critical");
            case "" -> new StatusInfo("Unknown", "status-serious");
            default -> new StatusInfo(phase, "status-serious");
        };
    }

    private static StatusInfo deployment(JsonNode item)
    {
        int desired = item.path("spec").path("replicas").asInt(0);
        int available = item.path("status").path("availableReplicas").asInt(0);
        String text = available + "/" + desired + " Ready";
        if (desired == 0)
        {
            return new StatusInfo(text, "");
        }
        if (available >= desired)
        {
            return new StatusInfo(text, "status-good");
        }
        if (available > 0)
        {
            return new StatusInfo(text, "status-warning");
        }
        return new StatusInfo(text, "status-critical");
    }

    private static StatusInfo node(JsonNode item)
    {
        for (JsonNode condition : item.path("status").path("conditions"))
        {
            if ("Ready".equals(condition.path("type").asText("")))
            {
                boolean ready = "True".equals(condition.path("status").asText(""));
                return ready ? new StatusInfo("Ready", "status-good") : new StatusInfo("NotReady", "status-critical");
            }
        }
        return new StatusInfo("Unknown", "status-serious");
    }
}
