package com.firebreak.incident.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of a severity definition. Wraps a UUID; plain UUID string in JSON. */
public record SeverityId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public SeverityId {
        Objects.requireNonNull(value, "value");
    }
}
