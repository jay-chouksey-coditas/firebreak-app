package com.firebreak.incident.api;

import com.firebreak.common.ServiceId;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** One delivery of an alert, already normalised and matched to services by integrations (decision D4). */
public record IngestAlert(
        AlertSource source,
        String fingerprint,
        String title,
        String description,
        AlertState state,
        URI sourceUrl,
        Map<String, String> labels,
        String payloadJson,
        Set<ServiceId> serviceIds,
        Instant firstSeenAt) {
}
