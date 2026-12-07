package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;

/** A team as stored. Leads and escalation contacts are always a subset of the members. */
public record TeamRecord(TeamId id, OrgId orgId, String name, OnCallScheduleRef onCallScheduleRef, boolean archived,
        Instant createdAt, List<UserId> memberIds, List<UserId> leadIds, List<UserId> escalationContactIds) {

    public TeamRecord {
        memberIds = List.copyOf(memberIds);
        leadIds = List.copyOf(leadIds);
        escalationContactIds = List.copyOf(escalationContactIds);
    }

    public TeamSummary toSummary() {
        return new TeamSummary(id, name, memberIds, leadIds, escalationContactIds, onCallScheduleRef, archived);
    }
}
