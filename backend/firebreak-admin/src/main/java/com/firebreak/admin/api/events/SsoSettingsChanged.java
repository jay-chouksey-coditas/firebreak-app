package com.firebreak.admin.api.events;

import com.firebreak.admin.api.SsoProtocol;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** See specs section 5. */
public record SsoSettingsChanged(UUID eventId, OrgId orgId, Instant occurredAt, SsoProtocol protocol, boolean enforced)
        implements DomainEvent {

    public SsoSettingsChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(protocol, "protocol");
    }
}
