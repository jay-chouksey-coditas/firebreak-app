package com.firebreak.common;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a team. Wraps a UUID; plain UUID string in JSON. */
public record TeamId(UUID value) {

    public TeamId {
        Objects.requireNonNull(value, "value");
    }
}
