package de.subnix.resource;

import java.util.Set;

public record AccessEntry(String resource, boolean namespaced, Set<String> allowedVerbs)
{
}
