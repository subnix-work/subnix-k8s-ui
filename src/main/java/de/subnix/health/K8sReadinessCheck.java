package de.subnix.health;

import de.subnix.k8s.KubernetesClientProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * Cheapest real round trip to the default-context cluster (getKubernetesVersion(),
 * analogous to the predecessor's `kubectl get --raw /healthz` choice) --
 * used both for the Docker HEALTHCHECK and as the basis for the frontend's
 * own startup reachability check.
 */
@Readiness
@ApplicationScoped
public class K8sReadinessCheck implements HealthCheck
{
    @Inject
    KubernetesClientProvider provider;

    @Override
    public HealthCheckResponse call()
    {
        try
        {
            provider.forContext(null).getKubernetesVersion();
            return HealthCheckResponse.up("kubernetes-cluster");
        }
        catch (Exception e)
        {
            return HealthCheckResponse.named("kubernetes-cluster")
                .down()
                .withData("error", String.valueOf(e.getMessage()))
                .build();
        }
    }
}
