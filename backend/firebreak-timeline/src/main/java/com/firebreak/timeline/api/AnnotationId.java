package com.firebreak.timeline.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of an annotation on a timeline entry. Wraps a UUID; plain UUID string in JSON. */
public record AnnotationId(@JsonValue UUID value) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public AnnotationId {
        Objects.requireNonNull(value, "value");
    }

    public static AnnotationId random() {
        return new AnnotationId(UUID.randomUUID());
    }
}
