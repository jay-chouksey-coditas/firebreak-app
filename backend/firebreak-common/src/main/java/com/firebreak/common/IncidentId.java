package com.firebreak.common;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a incident. Wraps a UUID; plain UUID string in JSON. */
public record IncidentId(UUID value) {

    public IncidentId {
        Objects.requireNonNull(value, "value");
    }
}
