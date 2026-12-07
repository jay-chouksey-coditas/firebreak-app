package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** An incident, or a triage item while it is DETECTED ({@code number} is null until it is declared). */
public record IncidentView(
        IncidentId id,
        OrgId orgId,
        Long number,
        String title,
        IncidentTypeId typeId,
        SeverityId severityId,
        IncidentState state,
        Visibility visibility,
        Set<ServiceId> affectedServiceIds,
        UserId declaredBy,
        DeclarationSource declarationSource,
        TriageOrigin triageOrigin,
        UserId reportedBy,
        String reportText,
        DeclineReason declineReason,
        IncidentId mergedIntoId,
        boolean falseAlarm,
        boolean closedWithoutPir,
        int reopenCount,
        KeyTimestamps timestamps,
        List<IncidentLink> externalLinks,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public IncidentView {
        affectedServiceIds = affectedServiceIds == null ? Set.of() : Set.copyOf(affectedServiceIds);
        externalLinks = externalLinks == null ? List.of() : List.copyOf(externalLinks);
    }
}
