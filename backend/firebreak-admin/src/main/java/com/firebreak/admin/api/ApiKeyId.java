package com.firebreak.admin.api;

import java.util.Objects;
import java.util.UUID;

/** Identifier of an API key. */
public record ApiKeyId(UUID value) {

    public ApiKeyId {
        Objects.requireNonNull(value, "value");
    }
}
