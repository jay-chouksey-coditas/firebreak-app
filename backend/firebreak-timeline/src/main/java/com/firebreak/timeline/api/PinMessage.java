package com.firebreak.timeline.api;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;

/**
 * A chat message pinned to the timeline, handed in by integrations (FR-DOC-02). integrations maps channel to incident and
 * the chat user to a UserId (null when the author has no Firebreak account) and copies the text at pin time.
 */
public record PinMessage(
        OrgId orgId,
        IncidentId incidentId,
        String source,
        String channelId,
        String messageId,
        String permalink,
        String text,
        Instant postedAt,
        UserId authorUserId,
        String authorDisplayName,
        Actor pinnedBy) {
}
