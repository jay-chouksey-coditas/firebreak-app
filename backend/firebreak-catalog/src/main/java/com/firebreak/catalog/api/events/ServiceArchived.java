package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A service was archived. */
public record ServiceArchived(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, ServiceId serviceId) implements DomainEvent {

    public ServiceArchived {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(serviceId, "serviceId");
    }
}
