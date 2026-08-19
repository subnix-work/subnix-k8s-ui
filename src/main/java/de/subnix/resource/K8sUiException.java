package de.subnix.resource;

import io.fabric8.kubernetes.client.KubernetesClientException;

/**
 * Uniform error surfaced from any Kubernetes-facing service to the Vaadin
 * views -- carries an HTTP-ish status and the cluster's own error message,
 * analogous to the predecessor's ApiError envelope, so every view can
 * catch one exception type and show a Notification instead of leaving a
 * failed call to fail silently.
 */
public class K8sUiException extends RuntimeException
{
    private final int status;

    public K8sUiException(int status, String message)
    {
        super(message);
        this.status = status;
    }

    public K8sUiException(int status, String message, Throwable cause)
    {
        super(message, cause);
        this.status = status;
    }

    public int status()
    {
        return status;
    }

    public static K8sUiException from(KubernetesClientException e)
    {
        int code = e.getCode() > 0 ? e.getCode() : 502;
        String message = e.getStatus() != null && e.getStatus().getMessage() != null
            ? e.getStatus().getMessage()
            : e.getMessage();
        return new K8sUiException(code, message, e);
    }
}
