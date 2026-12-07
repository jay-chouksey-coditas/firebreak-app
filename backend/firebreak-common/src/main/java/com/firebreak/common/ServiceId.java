package com.firebreak.common;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a service. Wraps a UUID; plain UUID string in JSON. */
public record ServiceId(UUID value) {

    public ServiceId {
        Objects.requireNonNull(value, "value");
    }
}
