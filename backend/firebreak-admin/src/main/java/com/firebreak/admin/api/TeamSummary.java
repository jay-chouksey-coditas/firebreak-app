package com.firebreak.admin.api;

import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.Objects;

/** Read model of a team for other modules. */
public record TeamSummary(
        TeamId id,
        String name,
        List<UserId> memberIds,
        List<UserId> leadIds,
        List<UserId> escalationContactIds,
        OnCallScheduleRef onCallScheduleRef,
        boolean archived) {

    public TeamSummary {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        memberIds = List.copyOf(memberIds);
        leadIds = List.copyOf(leadIds);
        escalationContactIds = List.copyOf(escalationContactIds);
    }
}
