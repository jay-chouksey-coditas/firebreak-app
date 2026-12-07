package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.AlertId;
import java.util.List;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Alerts were linked to an incident (merge of a triage item). */
public record AlertsLinked(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, List<AlertId> alertIds)
        implements IncidentEvent, PushedToClients {

    public AlertsLinked {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
