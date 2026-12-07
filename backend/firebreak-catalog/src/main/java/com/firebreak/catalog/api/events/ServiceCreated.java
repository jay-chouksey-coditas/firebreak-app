package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A service was created (specs 5). */
public record ServiceCreated(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, ServiceId serviceId, String key, String name, TeamId owningTeamId, Tier tier) implements DomainEvent {

    public ServiceCreated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(serviceId, "serviceId");
    }
}
