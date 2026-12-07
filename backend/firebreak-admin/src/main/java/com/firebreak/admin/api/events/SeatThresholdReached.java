package com.firebreak.admin.api.events;

import com.firebreak.admin.api.SeatLimitKind;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record SeatThresholdReached(UUID eventId, OrgId orgId, Instant occurredAt, int used, int limit, SeatLimitKind kind)
        implements PushedToClients {

    public SeatThresholdReached {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(kind, "kind");
    }
}
