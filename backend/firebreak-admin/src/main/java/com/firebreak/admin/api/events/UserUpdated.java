package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record UserUpdated(UUID eventId, OrgId orgId, Instant occurredAt, UserId userId, String name, boolean contactMethodsChanged)
        implements DomainEvent {

    public UserUpdated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(userId, "userId");
    }
}
