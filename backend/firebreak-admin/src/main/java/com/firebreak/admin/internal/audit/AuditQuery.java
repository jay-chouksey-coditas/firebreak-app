package com.firebreak.admin.internal.audit;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.ValidationException;
import java.time.Instant;
import java.util.List;

/** Filters for listing audit entries. {@code from} and {@code to} are both inclusive (UTC). All fields optional. */
public record AuditQuery(
        String entityType,
        String entityId,
        String actorId,
        AuditEvent.Action action,
        Instant from,
        Instant to) {

    public static AuditQuery none() {
        return new AuditQuery(null, null, null, null, null, null);
    }

    public AuditQuery {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ValidationException("Invalid audit filter", List.of("from must not be after to"));
        }
    }
}
