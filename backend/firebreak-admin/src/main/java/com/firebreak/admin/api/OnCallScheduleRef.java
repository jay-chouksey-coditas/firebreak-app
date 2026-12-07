package com.firebreak.admin.api;

import java.util.Objects;

/** Pointer to a schedule in an external on-call tool. Connection and credentials live in integrations. */
public record OnCallScheduleRef(OnCallProvider provider, String externalScheduleId) {

    public OnCallScheduleRef {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(externalScheduleId, "externalScheduleId");
        if (externalScheduleId.isBlank()) {
            throw new IllegalArgumentException("externalScheduleId must not be blank");
        }
    }
}
