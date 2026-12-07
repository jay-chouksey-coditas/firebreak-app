package com.firebreak.timeline.internal.port;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.TimelineEntryId;
import java.time.Instant;
import java.util.List;

/**
 * The audit history of one entry, read from the audit store owned by admin (specs 7 /history). Read only: timeline has no
 * way to change audit records (NFR-07).
 */
public interface HistoryPort {

    record Item(AuditEvent.Action action, Actor actor, Instant occurredAt, String before, String after) {
    }

    /** Oldest first: the CREATED record, then every change. */
    List<Item> history(OrgId org, TimelineEntryId entry);
}
