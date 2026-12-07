package com.firebreak.admin.api.spi;

import com.firebreak.common.IncidentId;
import java.util.Objects;

/** What an audit entry is about, so a filter can decide whether a viewer may see it. */
public record AuditEntryRef(String entityType, String entityId, IncidentId incidentId) {

    public AuditEntryRef {
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(entityId, "entityId");
    }
}
