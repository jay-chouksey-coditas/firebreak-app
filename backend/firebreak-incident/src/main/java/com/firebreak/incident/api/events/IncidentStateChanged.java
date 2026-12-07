package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.Visibility;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An incident moved to another state (specs 5). */
public record IncidentStateChanged(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, IncidentState from, IncidentState to, String reason, boolean reopened, SeverityId severityId, Visibility visibility, boolean falseAlarm, boolean pirRequired, boolean closedWithoutPir)
        implements IncidentEvent, PushedToClients {

    public IncidentStateChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
