package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** An alert linked to a triage item or an incident. */
public record AlertView(
        AlertId id,
        AlertSource source,
        String fingerprint,
        String title,
        AlertState state,
        URI sourceUrl,
        Map<String, String> labels,
        Set<ServiceId> serviceIds,
        IncidentId incidentId,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant resolvedAt) {

    public AlertView {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        serviceIds = serviceIds == null ? Set.of() : Set.copyOf(serviceIds);
    }
}
