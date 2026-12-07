package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.DeclineReason;
import java.util.List;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A triage item was dismissed or merged into an incident. */
public record TriageItemDeclined(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, DeclineReason reason, IncidentId mergedIntoId, List<AlertId> movedAlertIds)
        implements IncidentEvent, PushedToClients {

    public TriageItemDeclined {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
