package com.firebreak.incident.api;

/** Create or update an incident type. {@code defaultVisibility} defaults to STANDARD. */
public record SaveIncidentType(String name, String description, SeverityId defaultSeverityId, Visibility defaultVisibility) {
}
