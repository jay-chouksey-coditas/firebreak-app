package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentTypeId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Title or type of an incident changed; carries the new values. */
public record IncidentDetailsUpdated(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, String title, IncidentTypeId typeId)
        implements IncidentEvent, PushedToClients {

    public IncidentDetailsUpdated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
