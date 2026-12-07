package com.firebreak.timeline.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.Origin;
import com.firebreak.timeline.api.TimelineEntryId;
import com.firebreak.timeline.api.TimelineEntryType;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An entry was added to the timeline (specs 5). Carries the title and ids only, never the body, so a push stays small
 * (NFR-05). occurredAt is when it was stored; entryOccurredAt is where it sits in the display order.
 */
public record TimelineEntryAdded(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, TimelineEntryId entryId, long sequence, TimelineEntryType type, Origin origin, Instant entryOccurredAt, String title, boolean backdated)
        implements IncidentEvent, PushedToClients {

    public TimelineEntryAdded {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(entryOccurredAt, "entryOccurredAt");
    }

    /** The timeline never records itself (decision G2). */
    @Override
    public boolean timelineVisible() {
        return false;
    }
}
