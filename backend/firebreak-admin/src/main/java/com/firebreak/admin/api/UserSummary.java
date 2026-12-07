package com.firebreak.admin.api;

import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.Objects;

/** Read model of a user for other modules. {@code email} is null once the user is anonymised. */
public record UserSummary(
        UserId id,
        String name,
        String email,
        OrgRole orgRole,
        UserStatus status,
        UserSource source,
        List<TeamId> teamIds,
        TeamId primaryTeamId) {

    public UserSummary {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(orgRole, "orgRole");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(source, "source");
        teamIds = List.copyOf(teamIds);
    }
}
