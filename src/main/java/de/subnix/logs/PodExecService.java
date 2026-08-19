package de.subnix.logs;

import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.ExecListener;
import de.subnix.k8s.KubernetesClientProvider;
import de.subnix.resource.K8sUiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.function.Consumer;

/**
 * Interactive exec, direct to the API server's exec subresource -- no
 * local process, no local PTY. The predecessor had to shell out to a
 * local `kubectl exec -it` and give it a real local PTY (forkpty()) purely
 * because kubectl itself refuses (or silently degrades to non-interactive)
 * unless ITS OWN local stdin is a real terminal; none of that applies
 * here, since fabric8 talks to the API server's exec endpoint directly
 * over its own WebSocket connection and `withTTY()` requests the PTY
 * allocation from the remote kubelet, independent of anything local.
 */
@ApplicationScoped
public class PodExecService
{
    @Inject
    KubernetesClientProvider provider;

    public ExecSession start(String context, String namespace, String pod, String container, String shell,
        Consumer<String> onOutput)
    {
        try
        {
            var client = provider.forContext(context);
            var podResource = client.pods().inNamespace(namespace).withName(pod);
            var target = (container == null || container.isBlank()) ? podResource : podResource.inContainer(container);

            // NOT java.io.PipedInputStream -- see QueueInputStream's Javadoc, fabric8 explicitly rejects that
            // concrete class for readingInput(...).
            QueueInputStream stdin = new QueueInputStream();
            var out = new ImmediateOutputStream(onOutput);

            ExecListener listener = new ExecListener()
            {
                @Override
                public void onClose(int code, String reason)
                {
                    onOutput.accept("\r\n[session ended]\r\n");
                }
            };

            var watch = target
                .readingInput(stdin)
                .writingOutput(out)
                .writingError(out)
                .withTTY()
                .usingListener(listener)
                .exec(shell);

            return new ExecSession(watch, stdin);
        }
        catch (KubernetesClientException e)
        {
            throw K8sUiException.from(e);
        }
    }
}
