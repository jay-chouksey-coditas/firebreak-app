package com.firebreak.common;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Who changed what, when, with before/after JSON text (NFR-07). Not an {@link IncidentEvent}. */
public record AuditEvent(
        UUID eventId,
        OrgId orgId,
        Actor actor,
        String entityType,
        String entityId,
        Action action,
        String before,
        String after,
        Instant occurredAt) implements DomainEvent {

    public enum Action { CREATED, UPDATED, DELETED }

    public AuditEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entityType, "entityType");
        if (entityType.isBlank()) {
            throw new IllegalArgumentException("entityType must not be blank");
        }
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
