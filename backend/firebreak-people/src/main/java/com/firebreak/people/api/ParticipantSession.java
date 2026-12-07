package com.firebreak.people.api;

import java.time.Instant;

/** One stretch of presence; rejoining opens a new session. */
public record ParticipantSession(Instant joinedAt, Instant leftAt, JoinSource joinSource, LeaveReason leaveReason) {
}
