package com.firebreak.people.api;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.UUID;

/** One assignment row. In current() an empty slot has a null id and userId. */
public record RoleAssignmentView(RoleAssignmentId id, IncidentId incidentId, RoleDefinitionId roleId, String roleKey, String roleName,
        UserId userId, RoleAssignmentKind kind, Instant assignedAt, Actor assignedBy, Instant endedAt, RoleEndReason endedReason,
        String handoverNote, UUID shiftHandoverId) {
}
