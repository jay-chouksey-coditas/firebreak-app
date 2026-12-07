package com.firebreak.people.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;

/** Identifier of an incident role definition. Wraps a UUID; plain UUID string in JSON. */
public record RoleDefinitionId(@JsonValue UUID value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public RoleDefinitionId {
        Objects.requireNonNull(value, "value");
    }
}
