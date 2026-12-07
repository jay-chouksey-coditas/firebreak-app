package com.firebreak.timeline.api;

import com.firebreak.common.UserId;
import java.time.Instant;

/** A comment on a timeline entry. editedAt is null until the author edits it. */
public record AnnotationView(AnnotationId id, UserId author, String text, Instant createdAt, Instant editedAt) {
}
