package com.firebreak.incident.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of a alert. Wraps a UUID; plain UUID string in JSON. */
public record AlertId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public AlertId {
        Objects.requireNonNull(value, "value");
    }
}
