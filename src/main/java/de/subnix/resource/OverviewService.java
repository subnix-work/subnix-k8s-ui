package de.subnix.resource;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Node/namespace/pod counts + pod-phase tally for the dashboard -- 3 list() calls, aggregated client-side. */
@ApplicationScoped
public class OverviewService
{
    @Inject
    ResourceService resources;

    public OverviewInfo overview(String context)
    {
        int nodeCount = resources.list(context, "nodes").path("items").size();
        int namespaceCount = resources.list(context, "namespaces").path("items").size();

        JsonNode pods = resources.list(context, "pods").path("items");
        int running = 0;
        int pending = 0;
        int succeeded = 0;
        int failed = 0;
        int unknown = 0;
        for (JsonNode pod : pods)
        {
            switch (pod.path("status").path("phase").asText(""))
            {
                case "Running" -> running++;
                case "Pending" -> pending++;
                case "Succeeded" -> succeeded++;
                case "Failed" -> failed++;
                default -> unknown++;
            }
        }

        return new OverviewInfo(nodeCount, namespaceCount, pods.size(), running, pending, succeeded, failed, unknown);
    }
}
