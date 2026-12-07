package com.firebreak.admin.api.events;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record OrgRoleChanged(UUID eventId, OrgId orgId, Instant occurredAt, UserId userId, OrgRole oldRole, OrgRole newRole, Actor actor)
        implements PushedToClients {

    public OrgRoleChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(oldRole, "oldRole");
        Objects.requireNonNull(newRole, "newRole");
        Objects.requireNonNull(actor, "actor");
    }
}
