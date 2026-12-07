package com.firebreak.timeline.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of a timeline entry. Wraps a UUID; plain UUID string in JSON. */
public record TimelineEntryId(@JsonValue UUID value) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public TimelineEntryId {
        Objects.requireNonNull(value, "value");
    }

    public static TimelineEntryId random() {
        return new TimelineEntryId(UUID.randomUUID());
    }
}
