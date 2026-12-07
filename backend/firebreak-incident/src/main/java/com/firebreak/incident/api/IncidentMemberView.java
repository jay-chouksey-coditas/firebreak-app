package com.firebreak.incident.api;

import com.firebreak.common.Actor;
import com.firebreak.common.UserId;
import java.time.Instant;

/** A member of an incident. {@code reason} is set for BREAK_GLASS members. */
public record IncidentMemberView(UserId userId, MemberSource source, String reason, Actor addedBy, Instant addedAt) {
}
