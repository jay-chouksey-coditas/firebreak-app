package com.firebreak.incident.api;

import com.firebreak.common.ServiceId;

/** Filters of the incident list; all given filters combine with AND. {@code q} is a literal, case-insensitive substring of the title. */
public record IncidentFilter(IncidentState state, SeverityId severityId, IncidentTypeId typeId, ServiceId serviceId, String q) {

    public static IncidentFilter none() {
        return new IncidentFilter(null, null, null, null, null);
    }
}
