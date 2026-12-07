package com.firebreak.people.api;

import com.firebreak.common.UserId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** A participant with derived values; activeFor is zero when no session is open. */
public record ParticipantView(UserId userId, JoinSource joinSource, boolean seatless, List<ParticipantSession> sessions,
        List<String> currentRoleKeys, Instant firstJoinedAt, Instant lastLeftAt, Duration activeFor) {

    public ParticipantView {
        sessions = List.copyOf(sessions);
        currentRoleKeys = List.copyOf(currentRoleKeys);
    }
}
