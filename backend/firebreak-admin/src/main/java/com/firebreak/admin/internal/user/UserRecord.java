package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A user as stored. {@code teamIds} are the non-archived teams the user belongs to. */
public record UserRecord(UserId id, OrgId orgId, String name, String email, OrgRole role, UserStatus status,
        UserSource source, TeamId primaryTeamId, Instant createdAt, List<ContactMethod> contactMethods,
        Map<ExternalIdType, String> externalIds, List<TeamId> teamIds) {

    public UserRecord {
        contactMethods = List.copyOf(contactMethods);
        externalIds = Map.copyOf(externalIds);
        teamIds = List.copyOf(teamIds);
    }

    /** A user with no team memberships loaded. */
    public UserRecord(UserId id, OrgId orgId, String name, String email, OrgRole role, UserStatus status,
            UserSource source, TeamId primaryTeamId, Instant createdAt, List<ContactMethod> contactMethods,
            Map<ExternalIdType, String> externalIds) {
        this(id, orgId, name, email, role, status, source, primaryTeamId, createdAt, contactMethods, externalIds, List.of());
    }

    public UserSummary toSummary() {
        return new UserSummary(id, name, email, role, status, source, teamIds, primaryTeamId);
    }

    boolean holdsSeat() {
        return status == UserStatus.ACTIVE || status == UserStatus.INVITED;
    }
}
