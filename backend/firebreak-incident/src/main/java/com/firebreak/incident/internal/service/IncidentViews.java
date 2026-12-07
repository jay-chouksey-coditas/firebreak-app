package com.firebreak.incident.internal.service;

import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.KeyTimestamps;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import org.springframework.stereotype.Component;

/** Maps the aggregate to its public view. */
@Component
public class IncidentViews {

    private final IncidentRepository incidents;

    public IncidentViews(IncidentRepository incidents) {
        this.incidents = incidents;
    }

    public IncidentView of(Incident i) {
        Incident.Snapshot s = i.snapshot();
        return new IncidentView(s.id(), s.orgId(), s.number(), s.title(), s.typeId(), s.severityId(), s.state(), s.visibility(),
                s.services(), s.declaredBy(), s.declarationSource(), s.triageOrigin(), s.reportedBy(), s.reportText(),
                s.declineReason(), s.mergedIntoId(), s.falseAlarm(), s.closedWithoutPir(), s.reopenCount(),
                new KeyTimestamps(s.detectedAt(), s.declaredAt(), s.mitigatedAt(), s.resolvedAt(), s.closedAt()),
                incidents.links(s.id()), s.version(), s.createdAt(), s.updatedAt());
    }
}
