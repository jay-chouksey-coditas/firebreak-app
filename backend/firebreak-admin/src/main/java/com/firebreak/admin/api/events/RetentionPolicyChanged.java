package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record RetentionPolicyChanged(UUID eventId, OrgId orgId, Instant occurredAt, Integer incidentDataRetentionDays, int auditRetentionDays)
        implements DomainEvent {

    public RetentionPolicyChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
