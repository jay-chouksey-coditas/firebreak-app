package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The affected services of an incident changed. */
public record AffectedServicesChanged(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, Set<ServiceId> added, Set<ServiceId> removed, Set<ServiceId> current)
        implements IncidentEvent, PushedToClients {

    public AffectedServicesChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
