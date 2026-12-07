package com.firebreak.timeline.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.AnnotationId;
import com.firebreak.timeline.api.TimelineEntryId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An annotation was added to an entry, or one of its annotations was edited by its author. */
public record TimelineEntryAnnotated(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, TimelineEntryId entryId, AnnotationId annotationId)
        implements IncidentEvent, PushedToClients {

    public TimelineEntryAnnotated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(annotationId, "annotationId");
    }

    @Override
    public boolean timelineVisible() {
        return false;
    }
}
