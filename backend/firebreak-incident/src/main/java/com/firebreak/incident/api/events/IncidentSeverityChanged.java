package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.SeverityId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The severity of an incident changed. */
public record IncidentSeverityChanged(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, SeverityId fromSeverityId, SeverityId toSeverityId, int fromRank, int toRank, String reason)
        implements IncidentEvent, PushedToClients {

    public IncidentSeverityChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
