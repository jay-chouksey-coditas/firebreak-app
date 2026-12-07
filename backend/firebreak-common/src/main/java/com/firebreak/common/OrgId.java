package com.firebreak.common;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a org. Wraps a UUID; plain UUID string in JSON. */
public record OrgId(UUID value) {

    public OrgId {
        Objects.requireNonNull(value, "value");
    }
}
