package de.subnix.resource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Cross-checked against real `kubectl auth can-i --as=...` output on the
 * local cluster: the "default" ServiceAccount in the "default" namespace
 * cannot list pods or delete secrets (no RBAC bound to it); the real
 * "coredns" ServiceAccount in kube-system CAN list endpoints (it needs
 * that to function) but cannot get the cluster-scoped "namespaces"
 * resource.
 */
@QuarkusTest
class RbacAccessServiceTest
{
    @Inject
    RbacAccessService rbac;

    @Test
    void defaultServiceAccountHasNoRealPermissions()
    {
        var entries = rbac.effectiveAccess(null, "default", "default");
        assertTrue(entries.size() > 50, "expected discovery to cover most of the cluster's ~100 resource types, got "
            + entries.size());

        var pods = findEntry(entries, "pods");
        assertTrue(pods.isPresent());
        assertFalse(pods.get().allowedVerbs().contains("list"), "default SA must not be able to list pods");

        var secrets = findEntry(entries, "secrets");
        assertTrue(secrets.isPresent());
        assertFalse(secrets.get().allowedVerbs().contains("delete"), "default SA must not be able to delete secrets");
    }

    @Test
    void corednsServiceAccountHasItsRealRbacPermissions()
    {
        var entries = rbac.effectiveAccess(null, "kube-system", "coredns");

        var endpoints = findEntry(entries, "endpoints");
        assertTrue(endpoints.isPresent());
        assertTrue(endpoints.get().allowedVerbs().contains("list"), "coredns SA should be able to list endpoints");

        var namespaces = findEntry(entries, "namespaces");
        assertTrue(namespaces.isPresent());
        assertTrue(namespaces.get().namespaced() == false, "namespaces is cluster-scoped");
        assertFalse(namespaces.get().allowedVerbs().contains("get"), "coredns SA should not be able to get namespaces");
    }

    private static Optional<AccessEntry> findEntry(java.util.List<AccessEntry> entries, String resource)
    {
        return entries.stream().filter(e -> resource.equals(e.resource())).findFirst();
    }
}
