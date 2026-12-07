package com.firebreak.admin.internal.audit;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.UUID;

/**
 * One stored audit entry, exactly as written. {@code before} and {@code after} hold pseudonym tokens, never plain
 * personal data (B4). {@code seq} is the entry's position in its organisation's chain.
 */
public record AuditEntry(
        UUID id,
        OrgId orgId,
        long seq,
        UUID eventId,
        Actor actor,
        String entityType,
        String entityId,
        AuditEvent.Action action,
        String before,
        String after,
        Instant occurredAt,
        Instant recordedAt,
        String prevHash,
        String hash) {

    /** The fields the hash covers. */
    AuditChain.Fields fields() {
        return new AuditChain.Fields(orgId, eventId, actor, entityType, entityId, action, before, after, occurredAt,
                recordedAt);
    }
}
