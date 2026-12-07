package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import java.time.Instant;
import java.util.Set;

/** One row of the incident list. */
public record IncidentSummary(
        IncidentId id,
        Long number,
        String title,
        SeverityId severityId,
        IncidentState state,
        Visibility visibility,
        IncidentTypeId typeId,
        Set<ServiceId> affectedServiceIds,
        Instant declaredAt) {

    public IncidentSummary {
        affectedServiceIds = affectedServiceIds == null ? Set.of() : Set.copyOf(affectedServiceIds);
    }
}
