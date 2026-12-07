package com.firebreak.timeline.api;

import java.time.Instant;

/** A hand-written entry. title is required; body optional; occurredAt defaults to now and may be back-dated. */
public record AddManualEntry(String title, String body, Instant occurredAt) {
}
