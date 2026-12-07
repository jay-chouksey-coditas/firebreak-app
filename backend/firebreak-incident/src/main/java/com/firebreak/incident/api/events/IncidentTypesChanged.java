package com.firebreak.incident.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.ConfigChange;
import com.firebreak.incident.api.IncidentTypeId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An incident type changed (specs 5). Not pushed to clients. */
public record IncidentTypesChanged(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, IncidentTypeId typeId,
        ConfigChange change) implements DomainEvent {

    public IncidentTypesChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(change, "change");
    }
}
