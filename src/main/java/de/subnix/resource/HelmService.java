package de.subnix.resource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;

/** Helm release list/status/values/uninstall -- raw JSON/YAML from `helm` itself passed straight through, same "no re-modeling an external tool's own schema" reasoning as ResourceService's generic resource routes. */
@ApplicationScoped
public class HelmService
{
    @Inject
    HelmRunner helm;

    private final ObjectMapper mapper = new ObjectMapper();

    public JsonNode releases(String context)
    {
        return releases(context, null);
    }

    public JsonNode releases(String context, String namespace)
    {
        List<String> args = (namespace != null && !namespace.isBlank())
            ? List.of("list", "-n", namespace, "-o", "json")
            : List.of("list", "-A", "-o", "json");
        var result = helm.run(args, context);
        if (!result.success())
        {
            throw error(result);
        }
        try
        {
            return mapper.readTree(result.stdout());
        }
        catch (JsonProcessingException e)
        {
            throw new K8sUiException(502, "helm returned unparseable JSON", e);
        }
    }

    public JsonNode status(String context, String namespace, String name)
    {
        var result = helm.run(List.of("status", name, "-n", namespace, "-o", "json"), context);
        if (!result.success())
        {
            throw error(result);
        }
        try
        {
            return mapper.readTree(result.stdout());
        }
        catch (JsonProcessingException e)
        {
            throw new K8sUiException(502, "helm returned unparseable JSON", e);
        }
    }

    public String values(String context, String namespace, String name)
    {
        var result = helm.run(List.of("get", "values", name, "-n", namespace, "-o", "yaml"), context);
        if (!result.success())
        {
            throw error(result);
        }
        return result.stdout();
    }

    public void uninstall(String context, String namespace, String name)
    {
        var result = helm.runWithTimeout(List.of("uninstall", name, "-n", namespace), context, 60_000);
        if (!result.success())
        {
            throw error(result);
        }
    }

    private static K8sUiException error(HelmRunner.Result result)
    {
        String message = result.stderr() == null || result.stderr().isBlank()
            ? "helm exited with code " + result.exitCode()
            : result.stderr().trim();
        return new K8sUiException(result.timedOut() ? 504 : 502, message);
    }
}
