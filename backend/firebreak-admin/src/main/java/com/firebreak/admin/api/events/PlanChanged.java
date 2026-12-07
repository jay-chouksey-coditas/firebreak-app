package com.firebreak.admin.api.events;

import com.firebreak.admin.api.Plan;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record PlanChanged(UUID eventId, OrgId orgId, Instant occurredAt, Plan oldPlan, Plan newPlan, Integer purchasedSeats)
        implements PushedToClients {

    public PlanChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(oldPlan, "oldPlan");
        Objects.requireNonNull(newPlan, "newPlan");
    }
}
