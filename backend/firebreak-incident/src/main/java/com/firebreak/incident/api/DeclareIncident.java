package com.firebreak.incident.api;

import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Set;

/**
 * Declares an incident. Only {@code title} and {@code severityId} are required (FR-DEC-01). {@code declaredBy} and
 * {@code source} default to the caller and {@code WEB}; Slack and API callers (integrations) pass their own.
 */
public record DeclareIncident(
        String title,
        SeverityId severityId,
        IncidentTypeId typeId,
        Set<ServiceId> affectedServiceIds,
        Visibility visibility,
        Instant detectedAt,
        String impactSummary,
        UserId declaredBy,
        DeclarationSource source) {
}
