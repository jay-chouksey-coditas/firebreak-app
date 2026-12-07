package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record UserAnonymised(UUID eventId, OrgId orgId, Instant occurredAt, UserId userId, String displayName)
        implements DomainEvent {

    public UserAnonymised {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(displayName, "displayName");
    }
}
