package com.firebreak.timeline.api;

import java.time.Duration;
import java.time.Instant;

/**
 * Key timestamps of an incident and the response durations measured from detection (FR-DOC-04). Any value may be null: a
 * duration is null while its end point is missing. excludedFromMetrics marks declined incidents and false alarms (C3).
 */
public record KeyTimestamps(
        Instant detectedAt,
        Instant declaredAt,
        Instant acknowledgedAt,
        Instant mitigatedAt,
        Instant resolvedAt,
        Duration tta,
        Duration ttm,
        Duration ttr,
        boolean excludedFromMetrics,
        Instant updatedAt) {

    public static KeyTimestamps empty() {
        return new KeyTimestamps(null, null, null, null, null, null, null, null, false, null);
    }
}
