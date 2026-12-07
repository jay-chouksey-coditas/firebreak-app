package com.firebreak.admin.api.events;

import com.firebreak.admin.api.Plan;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record OrganisationCreated(UUID eventId, OrgId orgId, Instant occurredAt, String name, Plan plan)
        implements DomainEvent {

    public OrganisationCreated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(plan, "plan");
    }
}
