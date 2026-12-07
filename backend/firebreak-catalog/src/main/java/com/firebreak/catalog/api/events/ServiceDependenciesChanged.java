package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The direct dependencies of a service changed. */
public record ServiceDependenciesChanged(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, ServiceId serviceId, Set<ServiceId> added, Set<ServiceId> removed) implements DomainEvent {

    public ServiceDependenciesChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(serviceId, "serviceId");
        added = Set.copyOf(added);
        removed = Set.copyOf(removed);
    }
}
