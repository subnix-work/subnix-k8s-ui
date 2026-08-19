package de.subnix.resource;

public record OverviewInfo(int nodeCount, int namespaceCount, int podCount, int podsRunning, int podsPending,
    int podsSucceeded, int podsFailed, int podsUnknown)
{
}
