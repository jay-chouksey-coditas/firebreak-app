package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.AlertState;
import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An alert fired again or resolved. */
public record AlertStateChanged(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, AlertId alertId, AlertState state, URI sourceUrl, Instant lastSeenAt)
        implements IncidentEvent, PushedToClients {

    public AlertStateChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
