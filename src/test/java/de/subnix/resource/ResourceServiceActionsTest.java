package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** scale/restart/delete against a throwaway Deployment, fully self-managed (created/torn down here), against the real k3s cluster. */
@QuarkusTest
class ResourceServiceActionsTest
{
    private static final String NAME = "k8sui-phase6-actions-test";
    private static final String DEPLOYMENT_YAML = """
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: %s
          namespace: default
        spec:
          replicas: 1
          selector:
            matchLabels:
              app: %s
          template:
            metadata:
              labels:
                app: %s
            spec:
              containers:
              - name: nginx
                image: nginx
        """.formatted(NAME, NAME, NAME);

    @Inject
    ResourceService resources;

    @BeforeEach
    void createFixture()
    {
        resources.applyYaml(null, "default", DEPLOYMENT_YAML);
    }

    @AfterEach
    void deleteFixtureIfStillThere()
    {
        try
        {
            resources.delete(null, "deployments", "default", NAME);
        }
        catch (K8sUiException ignored)
        {
            // Already deleted by the test itself (deleteActuallyRemovesResource).
        }
    }

    @Test
    void scaleChangesReplicaCount()
    {
        resources.scale(null, "deployments", "default", NAME, 3);
        var reloaded = resources.get(null, "deployments", "default", NAME);
        assertEquals(3, reloaded.path("spec").path("replicas").asInt());
    }

    @Test
    void restartAddsRestartedAtAnnotation()
    {
        resources.restart(null, "deployments", "default", NAME);
        var reloaded = resources.get(null, "deployments", "default", NAME);
        String restartedAt = reloaded.path("spec").path("template").path("metadata")
            .path("annotations").path("kubectl.kubernetes.io/restartedAt").asText("");
        assertTrue(!restartedAt.isBlank(), "expected a restartedAt annotation, got: " + reloaded.path("spec"));
    }

    @Test
    void deleteActuallyRemovesResource()
    {
        resources.delete(null, "deployments", "default", NAME);
        var ex = assertThrows(K8sUiException.class, () -> resources.get(null, "deployments", "default", NAME));
        assertEquals(404, ex.status());
    }
}
