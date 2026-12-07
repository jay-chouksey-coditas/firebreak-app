package com.firebreak.incident.api;

/** An incident type (FR-DEC-06). Default roles, checklists and templates live in the owning modules, keyed by id. */
public record IncidentTypeView(IncidentTypeId id, String name, String description, SeverityId defaultSeverityId,
        Visibility defaultVisibility, boolean active) {
}
