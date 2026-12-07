package com.firebreak.admin.internal.audit;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import java.time.Instant;
import java.util.UUID;

/** An audit entry as shown to an admin: personal values restored from the vault where they still exist. */
public record AuditEntryView(
        UUID id,
        Actor actor,
        String entityType,
        String entityId,
        AuditEvent.Action action,
        String before,
        String after,
        Instant occurredAt,
        Instant recordedAt,
        String prevHash,
        String hash) {}
