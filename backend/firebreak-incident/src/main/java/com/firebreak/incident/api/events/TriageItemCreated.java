package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.AlertSource;
import com.firebreak.incident.api.TriageOrigin;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A triage item was created from an alert or a manual report. */
public record TriageItemCreated(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, String title, TriageOrigin triageOrigin, AlertId alertId, AlertSource source, UserId reportedBy, Set<ServiceId> serviceIds, Instant detectedAt)
        implements IncidentEvent, PushedToClients {

    public TriageItemCreated {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
