package de.subnix.resource;

public record PodMetricInfo(String namespace, String pod, String container, long cpuMillicores, long memoryBytes)
{
}
