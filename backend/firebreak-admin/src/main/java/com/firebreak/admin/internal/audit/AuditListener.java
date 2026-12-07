package com.firebreak.admin.internal.audit;

import com.firebreak.common.AuditEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Receives the {@link AuditEvent} every module publishes for its own changes. This is the only event Admin listens
 * to: it consumes nothing else from other modules.
 */
@Component
class AuditListener {

    private final AuditService audit;

    AuditListener(AuditService audit) {
        this.audit = audit;
    }

    @ApplicationModuleListener
    void on(AuditEvent event) {
        audit.append(event);
    }
}
