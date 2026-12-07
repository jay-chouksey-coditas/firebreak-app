package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A service's attributes changed; {@code changedFields} names what (may include alertMatchRules, ownerMissing). */
public record ServiceUpdated(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, ServiceId serviceId, String name, TeamId owningTeamId, Tier tier, OnCallReference onCallRef, Set<String> changedFields) implements DomainEvent {

    public ServiceUpdated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(serviceId, "serviceId");
        changedFields = Set.copyOf(changedFields);
    }
}
