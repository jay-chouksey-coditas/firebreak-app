package com.firebreak.admin.api;

import java.util.Objects;

/** One way to reach a user. Phone numbers are E.164; at most one method per type is primary. */
public record ContactMethod(ContactMethodType type, String value, boolean primary) {

    public ContactMethod {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("value must not be blank");
        }
    }
}
