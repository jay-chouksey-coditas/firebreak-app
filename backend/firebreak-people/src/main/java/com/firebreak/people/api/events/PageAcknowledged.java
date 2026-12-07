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

/** A page was acknowledged; the first human ack is the TTA source. */
public record PageAcknowledged(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, PageId pageId, UserId acknowledgedBy, AckSource ackSource, Instant ackAt)
        implements IncidentEvent, PushedToClients {

    public PageAcknowledged {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
