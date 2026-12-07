package com.firebreak.people.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of one role assignment row. Wraps a UUID; plain UUID string in JSON. */
public record RoleAssignmentId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public RoleAssignmentId {
        Objects.requireNonNull(value, "value");
    }
}
