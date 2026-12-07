package com.firebreak.incident.api;

import java.net.URI;
import java.util.Objects;

/** The Slack channel or video bridge of an incident, set by integrations (FR-DEC-04). */
public record IncidentLink(LinkKind kind, URI url, String label) {
    public IncidentLink {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(url, "url");
    }
}
