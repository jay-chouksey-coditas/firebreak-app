package com.firebreak.common;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a user. Wraps a UUID; plain UUID string in JSON. */
public record UserId(UUID value) {

    public UserId {
        Objects.requireNonNull(value, "value");
    }
}
