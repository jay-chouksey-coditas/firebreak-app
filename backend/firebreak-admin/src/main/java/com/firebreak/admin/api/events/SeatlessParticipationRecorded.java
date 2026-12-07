package com.firebreak.admin.api.events;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record SeatlessParticipationRecorded(UUID eventId, OrgId orgId, Instant occurredAt, UserId userId, IncidentId incidentId, Instant grantedAt, boolean adminNotified)
        implements PushedToClients {

    public SeatlessParticipationRecorded {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(grantedAt, "grantedAt");
    }
}
