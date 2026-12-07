package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.UserStatus;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.Map;

/**
 * Who to page when a team has no on-call tool (decision D1): its escalation contacts, else its leads, else its
 * members. Only ACTIVE users count, and the fallback applies when the chosen group has no ACTIVE user left (G-15).
 */
public final class EscalationContacts {

    private EscalationContacts() {}

    public static List<UserId> choose(TeamRecord team, Map<UserId, UserStatus> statusOf) {
        for (List<UserId> group : List.of(team.escalationContactIds(), team.leadIds(), team.memberIds())) {
            List<UserId> active = group.stream().filter(u -> statusOf.get(u) == UserStatus.ACTIVE).toList();
            if (!active.isEmpty()) {
                return active;
            }
        }
        return List.of();
    }
}
