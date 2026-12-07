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

/** A page reached its first channel or the on-call tool (NFR-04). */
public record PageDispatched(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, PageId pageId, PageRoute route, OnCallTool tool, List<PageChannel> channels, boolean fallback, long dispatchLatencyMs)
        implements IncidentEvent, PushedToClients {

    public PageDispatched {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
