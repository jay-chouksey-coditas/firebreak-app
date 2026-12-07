package com.firebreak.people.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of a page. Wraps a UUID; plain UUID string in JSON. */
public record PageId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public PageId {
        Objects.requireNonNull(value, "value");
    }
}
