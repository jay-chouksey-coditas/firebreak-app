package com.firebreak.timeline.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The key timestamps or the durations of an incident changed (pir and reporting consume this). Durations are ISO-8601
 * {@link Duration}s; a null value means the end point is still missing.
 */
public record KeyTimestampsUpdated(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, Instant detectedAt, Instant declaredAt, Instant acknowledgedAt, Instant mitigatedAt, Instant resolvedAt, Duration tta, Duration ttm, Duration ttr, boolean excludedFromMetrics)
        implements IncidentEvent, PushedToClients {

    public KeyTimestampsUpdated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }

    @Override
    public boolean timelineVisible() {
        return false;
    }
}
