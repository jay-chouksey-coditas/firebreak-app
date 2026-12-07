package com.firebreak.incident.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A key timestamp was corrected (not pushed to clients). */
public record KeyTimestampsCorrected(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, String field, Instant oldValue, Instant newValue)
        implements IncidentEvent {

    public KeyTimestampsCorrected {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
