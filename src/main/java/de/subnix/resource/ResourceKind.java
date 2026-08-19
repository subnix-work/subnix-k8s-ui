package de.subnix.resource;

import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import java.util.List;
import java.util.Set;

/**
 * Static catalog of the resource kinds this UI can list -- the URL-segment
 * kind name (used verbatim in the "resources/:kind" route param), a
 * display label, a SideNav group (navGroup), and the group/version/plural
 * needed to build a {@link ResourceDefinitionContext} for the generic
 * fabric8 client (see ResourceService). Kept as a hardcoded table rather
 * than API-discovery at startup -- all 21 kinds are GA standard resources
 * with long-stable API versions, and a static table keeps the SideNav
 * order/grouping deterministic.
 */
public record ResourceKind(String kind, String label, String navGroup, String apiGroup, String apiVersion,
    String plural, String modelKind)
{
    public static final List<ResourceKind> ALL = List.of(
        new ResourceKind("nodes", "Nodes", "Cluster", "", "v1", "nodes", "Node"),
        new ResourceKind("namespaces", "Namespaces", "Cluster", "", "v1", "namespaces", "Namespace"),
        new ResourceKind("pods", "Pods", "Workloads", "", "v1", "pods", "Pod"),
        new ResourceKind("deployments", "Deployments", "Workloads", "apps", "v1", "deployments", "Deployment"),
        new ResourceKind("replicasets", "ReplicaSets", "Workloads", "apps", "v1", "replicasets", "ReplicaSet"),
        new ResourceKind("statefulsets", "StatefulSets", "Workloads", "apps", "v1", "statefulsets", "StatefulSet"),
        new ResourceKind("daemonsets", "DaemonSets", "Workloads", "apps", "v1", "daemonsets", "DaemonSet"),
        new ResourceKind("jobs", "Jobs", "Workloads", "batch", "v1", "jobs", "Job"),
        new ResourceKind("cronjobs", "CronJobs", "Workloads", "batch", "v1", "cronjobs", "CronJob"),
        new ResourceKind("services", "Services", "Network", "", "v1", "services", "Service"),
        new ResourceKind("ingresses", "Ingresses", "Network", "networking.k8s.io", "v1", "ingresses", "Ingress"),
        new ResourceKind("configmaps", "ConfigMaps", "Config", "", "v1", "configmaps", "ConfigMap"),
        new ResourceKind("secrets", "Secrets", "Config", "", "v1", "secrets", "Secret"),
        new ResourceKind("persistentvolumes", "PersistentVolumes", "Storage", "", "v1", "persistentvolumes",
            "PersistentVolume"),
        new ResourceKind("persistentvolumeclaims", "PersistentVolumeClaims", "Storage", "", "v1",
            "persistentvolumeclaims", "PersistentVolumeClaim"),
        new ResourceKind("storageclasses", "StorageClasses", "Storage", "storage.k8s.io", "v1", "storageclasses",
            "StorageClass"),
        new ResourceKind("serviceaccounts", "ServiceAccounts", "Access Control", "", "v1", "serviceaccounts",
            "ServiceAccount"),
        new ResourceKind("roles", "Roles", "Access Control", "rbac.authorization.k8s.io", "v1", "roles", "Role"),
        new ResourceKind("rolebindings", "RoleBindings", "Access Control", "rbac.authorization.k8s.io", "v1",
            "rolebindings", "RoleBinding"),
        new ResourceKind("clusterroles", "ClusterRoles", "Access Control", "rbac.authorization.k8s.io", "v1",
            "clusterroles", "ClusterRole"),
        new ResourceKind("clusterrolebindings", "ClusterRoleBindings", "Access Control",
            "rbac.authorization.k8s.io", "v1", "clusterrolebindings", "ClusterRoleBinding"));

    /**
     * Kinds with no Namespace in their metadata -- the Namespace grid column
     * is hidden for these; also drives whether ResourceDefinitionContext is
     * built as namespace-scoped.
     */
    private static final Set<String> CLUSTER_SCOPED = Set.of(
        "nodes", "namespaces", "persistentvolumes", "storageclasses", "clusterroles", "clusterrolebindings");

    /** Placeholder namespace for cluster-scoped kinds -- ResourceService's namespace param is ignored for these anyway. */
    public static final String CLUSTER_SCOPED_NS = "cluster-scoped";

    private static final Set<String> SCALABLE = Set.of("deployments", "statefulsets", "replicasets");
    private static final Set<String> RESTARTABLE = Set.of("deployments", "statefulsets", "daemonsets");

    public boolean namespaced()
    {
        return !CLUSTER_SCOPED.contains(kind);
    }

    public static boolean namespaced(String kind)
    {
        return !CLUSTER_SCOPED.contains(kind);
    }

    public static boolean scalable(String kind)
    {
        return SCALABLE.contains(kind);
    }

    public static boolean restartable(String kind)
    {
        return RESTARTABLE.contains(kind);
    }

    public static ResourceKind byKind(String kind)
    {
        return ALL.stream()
            .filter(rk -> rk.kind().equals(kind))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown resource kind: " + kind));
    }

    public ResourceDefinitionContext toResourceDefinitionContext()
    {
        return new ResourceDefinitionContext.Builder()
            .withGroup(apiGroup.isEmpty() ? null : apiGroup)
            .withVersion(apiVersion)
            .withPlural(plural)
            .withKind(modelKind)
            .withNamespaced(namespaced())
            .build();
    }
}
