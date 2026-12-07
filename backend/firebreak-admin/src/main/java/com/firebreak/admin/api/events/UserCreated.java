package com.firebreak.admin.api.events;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record UserCreated(UUID eventId, OrgId orgId, Instant occurredAt, UserId userId, String name, String email, OrgRole orgRole, UserSource source)
        implements DomainEvent {

    public UserCreated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(orgRole, "orgRole");
        Objects.requireNonNull(source, "source");
    }
}
