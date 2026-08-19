package de.subnix.k8s;

import io.fabric8.kubernetes.api.model.Config;
import io.fabric8.kubernetes.api.model.NamedContext;
import io.fabric8.kubernetes.client.internal.KubeConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads context names + the current-context straight out of the resolved
 * kubeconfig file(s) (same file-resolution rule as
 * io.fabric8.kubernetes.client.Config itself, via getKubeconfigFilenames()
 * -- handles KUBECONFIG env var, including multi-path, and the
 * ~/.kube/config default). No cluster round trip needed for this, unlike
 * the predecessor's `kubectl config view` (which round-tripped through a
 * subprocess but was equally local-file-only under the hood).
 */
@ApplicationScoped
public class KubeconfigContexts
{
    public List<String> contextNames()
    {
        Set<String> names = new LinkedHashSet<>();
        for (String filename : io.fabric8.kubernetes.client.Config.getKubeconfigFilenames())
        {
            Config parsed = parseQuietly(filename);
            if (parsed == null)
            {
                continue;
            }
            for (NamedContext ctx : parsed.getContexts())
            {
                names.add(ctx.getName());
            }
        }
        return List.copyOf(names);
    }

    public String currentContextName()
    {
        for (String filename : io.fabric8.kubernetes.client.Config.getKubeconfigFilenames())
        {
            Config parsed = parseQuietly(filename);
            if (parsed != null && parsed.getCurrentContext() != null && !parsed.getCurrentContext().isBlank())
            {
                return parsed.getCurrentContext();
            }
        }
        return null;
    }

    private Config parseQuietly(String filename)
    {
        File file = new File(filename);
        if (!file.isFile())
        {
            return null;
        }
        try
        {
            return KubeConfigUtils.parseConfig(file);
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
