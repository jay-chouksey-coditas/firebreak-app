package com.firebreak.people.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A role got a holder (assign, reassign, declarer as IC). */
public record RoleAssigned(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, RoleDefinitionId roleId, String roleKey, UserId userId, UserId previousUserId, RoleAssignmentKind kind, String note)
        implements IncidentEvent, PushedToClients {

    public RoleAssigned {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
