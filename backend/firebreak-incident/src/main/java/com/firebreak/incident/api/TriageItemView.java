package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * An open triage item. {@code allAlertsResolved} is true when there is at least one alert and every alert is RESOLVED
 * (decision C1). {@code suggestedSeverityId} is filled by the alert severity mapping (decision C4, v1) and is null until then.
 */
public record TriageItemView(
        IncidentId id,
        String title,
        TriageOrigin triageOrigin,
        Set<ServiceId> affectedServiceIds,
        Instant detectedAt,
        UserId reportedBy,
        String reportText,
        List<AlertView> alerts,
        boolean allAlertsResolved,
        SeverityId suggestedSeverityId,
        long version) {

    public TriageItemView {
        affectedServiceIds = affectedServiceIds == null ? Set.of() : Set.copyOf(affectedServiceIds);
        alerts = alerts == null ? List.of() : List.copyOf(alerts);
    }
}
