package com.firebreak.incident.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of a incident type. Wraps a UUID; plain UUID string in JSON. */
public record IncidentTypeId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public IncidentTypeId {
        Objects.requireNonNull(value, "value");
    }
}
