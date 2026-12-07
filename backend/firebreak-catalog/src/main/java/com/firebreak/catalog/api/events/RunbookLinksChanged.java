package com.firebreak.catalog.api.events;

import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.OrgId;
import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.common.ServiceId;
import java.util.List;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The runbook links of a service were replaced; {@code links} is the new list. */
public record RunbookLinksChanged(UUID eventId, OrgId orgId, Instant occurredAt, Actor actor, ServiceId serviceId, List<RunbookLink> links) implements DomainEvent {

    public RunbookLinksChanged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(serviceId, "serviceId");
        links = List.copyOf(links);
    }
}
