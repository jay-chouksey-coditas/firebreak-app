package com.firebreak.admin.api.events;

import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record TeamUpdated(UUID eventId, OrgId orgId, Instant occurredAt, TeamId teamId, String name, OnCallScheduleRef onCallScheduleRef)
        implements DomainEvent {

    public TeamUpdated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(teamId, "teamId");
        Objects.requireNonNull(name, "name");
    }
}
