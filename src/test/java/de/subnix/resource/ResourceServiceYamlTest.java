package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Exercises getYaml/applyYaml against real, throwaway objects on the local
 * k3s cluster -- created and torn down entirely through ResourceService
 * itself (applyYaml can create via Server-Side Apply, no pre-existing
 * kubectl-managed fixture needed), so re-running this test never depends
 * on or corrupts state left over from a previous run (an earlier version
 * of this test relied on a kubectl-created fixture and leaked it, which
 * silently broke ResourceServiceTest's hardcoded ClusterRole count on the
 * next full-suite run -- fixed by owning the whole fixture lifecycle
 * here).
 */
@QuarkusTest
class ResourceServiceYamlTest
{
    private static final String CONFIGMAP_YAML = """
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: k8sui-phase5-test
          namespace: default
        data:
          foo: bar
        """;

    private static final String CLUSTERROLE_YAML = """
        apiVersion: rbac.authorization.k8s.io/v1
        kind: ClusterRole
        metadata:
          name: k8sui-phase5-test
        rules:
        - apiGroups: [""]
          resources: ["pods"]
          verbs: ["get"]
        """;

    @Inject
    ResourceService resources;

    @BeforeEach
    void createFixtures()
    {
        resources.applyYaml(null, "default", CONFIGMAP_YAML);
        resources.applyYaml(null, null, CLUSTERROLE_YAML);
    }

    @AfterEach
    void deleteFixtures()
    {
        resources.delete(null, "configmaps", "default", "k8sui-phase5-test");
        resources.delete(null, "clusterroles", null, "k8sui-phase5-test");
    }

    @Test
    void getYamlThenApplyChangesNamespacedResource()
    {
        String yaml = resources.getYaml(null, "configmaps", "default", "k8sui-phase5-test");
        assertTrue(yaml.contains("foo: \"bar\""), "expected original value in YAML:\n" + yaml);

        String edited = yaml.replace("foo: \"bar\"", "foo: \"baz\"");
        resources.applyYaml(null, "default", edited);

        var reloaded = resources.get(null, "configmaps", "default", "k8sui-phase5-test");
        assertEquals("baz", reloaded.path("data").path("foo").asText());
    }

    @Test
    void getYamlThenApplyChangesClusterScopedResource()
    {
        String yaml = resources.getYaml(null, "clusterroles", null, "k8sui-phase5-test");
        assertTrue(yaml.contains("k8sui-phase5-test"), "expected the object's own name in its YAML:\n" + yaml);

        String edited = yaml.replaceFirst("(?m)^metadata:\\n", "metadata:\n  labels:\n    phase5: \"applied\"\n");
        resources.applyYaml(null, null, edited);

        var reloaded = resources.get(null, "clusterroles", null, "k8sui-phase5-test");
        assertEquals("applied", reloaded.path("metadata").path("labels").path("phase5").asText());
    }
}
