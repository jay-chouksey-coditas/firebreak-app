package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.MemberSource;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A member was removed. */
public record IncidentMemberRemoved(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, UserId userId, MemberSource source)
        implements IncidentEvent, PushedToClients {

    public IncidentMemberRemoved {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
