package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

/** Cross-checked against real `helm list -A` output on the local cluster: subnix-rollout, traefik, traefik-crd. */
@QuarkusTest
class HelmServiceTest
{
    @Inject
    HelmService helm;

    @Test
    void listsRealReleasesAcrossAllNamespaces()
    {
        var releases = helm.releases(null);
        assertTrue(releases.isArray());
        var names = new java.util.ArrayList<String>();
        releases.forEach(r -> names.add(r.path("name").asText()));
        assertTrue(names.contains("subnix-rollout"), "expected subnix-rollout among: " + names);
        assertTrue(names.contains("traefik"), "expected traefik among: " + names);
    }

    @Test
    void listsRealReleasesFilteredByNamespace()
    {
        var releases = helm.releases(null, "subnix");
        var names = new java.util.ArrayList<String>();
        releases.forEach(r -> names.add(r.path("name").asText()));
        assertTrue(names.contains("subnix-rollout"));
        assertFalse(names.contains("traefik"), "traefik is in kube-system, must not appear when filtered to subnix");
    }

    @Test
    void statusReturnsRealReleaseInfo()
    {
        var status = helm.status(null, "subnix", "subnix-rollout");
        assertTrue(status.path("name").asText().equals("subnix-rollout"));
    }

    @Test
    void valuesReturnsRealYaml()
    {
        String yaml = helm.values(null, "subnix", "subnix-rollout");
        assertFalse(yaml.isBlank());
    }

    @Test
    void unknownReleaseThrowsClearError()
    {
        var ex = org.junit.jupiter.api.Assertions.assertThrows(K8sUiException.class,
            () -> helm.status(null, "default", "does-not-exist-release"));
        assertTrue(ex.getMessage() != null && !ex.getMessage().isBlank());
    }
}
