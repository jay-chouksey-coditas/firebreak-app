package com.firebreak.incident.api;

import java.time.Instant;

/** The key lifecycle timestamps of an incident (FR-DOC-04). Any of them may be null. */
public record KeyTimestamps(Instant detectedAt, Instant declaredAt, Instant mitigatedAt, Instant resolvedAt, Instant closedAt) {
}
