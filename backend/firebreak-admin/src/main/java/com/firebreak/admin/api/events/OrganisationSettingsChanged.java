package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** See specs section 5. */
public record OrganisationSettingsChanged(UUID eventId, OrgId orgId, Instant occurredAt, Set<String> changedFields)
        implements DomainEvent {

    public OrganisationSettingsChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(changedFields, "changedFields");
        changedFields = Set.copyOf(changedFields);
    }
}
