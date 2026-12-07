package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A non dry-run import finished; published after the per-service events. */
public record ServiceCatalogImported(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, UUID importId, int created, int updated, int archived, int unchanged) implements DomainEvent {

    public ServiceCatalogImported {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(importId, "importId");
    }
}
