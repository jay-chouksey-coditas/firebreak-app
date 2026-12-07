package com.firebreak.incident.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.ConfigChange;
import com.firebreak.incident.api.SeverityId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A severity definition changed (specs 5). Not pushed to clients. */
public record SeverityDefinitionsChanged(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, SeverityId severityId,
        ConfigChange change) implements DomainEvent {

    public SeverityDefinitionsChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(change, "change");
    }
}
