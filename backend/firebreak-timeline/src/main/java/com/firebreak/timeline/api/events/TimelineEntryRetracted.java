package com.firebreak.timeline.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.TimelineEntryId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A manual or pinned entry was retracted (soft removal). */
public record TimelineEntryRetracted(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, TimelineEntryId entryId, String reason)
        implements IncidentEvent, PushedToClients {

    public TimelineEntryRetracted {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entryId, "entryId");
    }

    @Override
    public boolean timelineVisible() {
        return false;
    }
}
