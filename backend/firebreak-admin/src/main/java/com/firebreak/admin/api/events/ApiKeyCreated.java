package com.firebreak.admin.api.events;

import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record ApiKeyCreated(UUID eventId, OrgId orgId, Instant occurredAt, ApiKeyId apiKeyId, String name, OrgRole role)
        implements DomainEvent {

    public ApiKeyCreated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(apiKeyId, "apiKeyId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(role, "role");
    }
}
