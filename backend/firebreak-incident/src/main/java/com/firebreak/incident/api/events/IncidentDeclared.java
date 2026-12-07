package com.firebreak.incident.api.events;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.DeclarationSource;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.Visibility;
import java.util.List;
import java.util.Set;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** An incident was declared or promoted from triage (specs 5). Drives the FR-DEC-04 side effects. */
public record IncidentDeclared(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor, long number, String title, SeverityId severityId, int severityRank, IncidentTypeId typeId, Visibility visibility, Set<ServiceId> affectedServiceIds, UserId declaredBy, DeclarationSource source, List<AlertId> alertIds, String impactSummary, Instant detectedAt, Instant declaredAt)
        implements IncidentEvent, PushedToClients {

    public IncidentDeclared {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(incidentId, "incidentId");
        Objects.requireNonNull(actor, "actor");
    }
}
