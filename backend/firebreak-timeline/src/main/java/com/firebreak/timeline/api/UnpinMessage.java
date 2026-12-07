package com.firebreak.timeline.api;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;

/** The pin reaction was removed: the pinned entry is retracted. */
public record UnpinMessage(OrgId orgId, IncidentId incidentId, String source, String channelId, String messageId, Actor unpinnedBy) {
}
