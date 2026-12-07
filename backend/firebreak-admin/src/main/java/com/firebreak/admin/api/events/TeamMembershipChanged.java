package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** See specs section 5. */
public record TeamMembershipChanged(UUID eventId, OrgId orgId, Instant occurredAt, TeamId teamId, Set<UserId> addedUserIds, Set<UserId> removedUserIds)
        implements DomainEvent {

    public TeamMembershipChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(teamId, "teamId");
        Objects.requireNonNull(addedUserIds, "addedUserIds");
        Objects.requireNonNull(removedUserIds, "removedUserIds");
        addedUserIds = Set.copyOf(addedUserIds);
        removedUserIds = Set.copyOf(removedUserIds);
    }
}
