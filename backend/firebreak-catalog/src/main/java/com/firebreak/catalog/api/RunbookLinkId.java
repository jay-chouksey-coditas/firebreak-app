package com.firebreak.catalog.api;

import java.util.Objects;
import java.util.UUID;

/** Identifier of a runbook link. Wraps a UUID. */
public record RunbookLinkId(UUID value) {

    public RunbookLinkId {
        Objects.requireNonNull(value, "value");
    }
}
