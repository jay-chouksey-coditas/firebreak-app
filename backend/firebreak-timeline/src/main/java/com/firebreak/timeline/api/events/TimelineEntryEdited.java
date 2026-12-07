package com.firebreak.timeline.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.TimelineEntryId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** An entry changed (title, body, occurredAt, retraction restored, or redacted evidence). version is the new version. */
public record TimelineEntryEdited(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, TimelineEntryId entryId, long version, List<String> changedFields)
        implements IncidentEvent, PushedToClients {

    public TimelineEntryEdited {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entryId, "entryId");
        changedFields = changedFields == null ? List.of() : List.copyOf(changedFields);
    }

    @Override
    public boolean timelineVisible() {
        return false;
    }
}
