package de.subnix.resource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.Event;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Comparator;
import java.util.List;

/**
 * Core v1 Events (client.v1().events(), matching what `kubectl get events`
 * itself reads), sorted by lastTimestamp descending client-side --
 * fabric8's generic list() has no server-side --sort-by equivalent, so
 * this replicates it after the fact instead. Context is an explicit
 * parameter -- see ResourceService's class Javadoc for why.
 */
@ApplicationScoped
public class EventsService
{
    @Inject
    KubernetesClientProvider provider;

    private final ObjectMapper mapper = new ObjectMapper();
    private final KubernetesSerialization serialization = new KubernetesSerialization();

    public JsonNode events(String context)
    {
        return events(context, null);
    }

    public JsonNode events(String context, String namespace)
    {
        try
        {
            var client = provider.forContext(context);
            List<Event> items = (namespace != null && !namespace.isBlank())
                ? client.v1().events().inNamespace(namespace).list().getItems()
                : client.v1().events().inAnyNamespace().list().getItems();
            List<Event> sorted = items.stream()
                .sorted(Comparator.comparing(EventsService::sortKey).reversed())
                .toList();
            ObjectNode root = mapper.createObjectNode();
            ArrayNode array = root.putArray("items");
            for (Event event : sorted)
            {
                array.add(toJson(event));
            }
            return root;
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }

    private static String sortKey(Event event)
    {
        if (event.getLastTimestamp() != null && !event.getLastTimestamp().isBlank())
        {
            return event.getLastTimestamp();
        }
        if (event.getEventTime() != null && event.getEventTime().getTime() != null)
        {
            return event.getEventTime().getTime();
        }
        return "";
    }

    private JsonNode toJson(Event event)
    {
        try
        {
            return mapper.readTree(serialization.asJson(event));
        }
        catch (JsonProcessingException e)
        {
            throw new K8sUiException(500, "Failed to parse serialized event", e);
        }
    }
}
