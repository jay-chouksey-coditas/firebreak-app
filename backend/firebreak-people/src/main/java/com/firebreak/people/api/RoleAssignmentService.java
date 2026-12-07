package com.firebreak.people.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.Optional;

/** Roles of one incident (FR-PPL-02). History is never deleted. */
public interface RoleAssignmentService {

    /** One entry per non-archived role, including empty slots. */
    List<RoleAssignmentView> current(IncidentId incident);

    /** All rows in assignment order, with notes. */
    List<RoleAssignmentView> history(IncidentId incident);

    Optional<UserId> holderOf(IncidentId incident, String roleKey);

    /** Replaces the current holder, if any. Notes are optional. */
    RoleAssignmentView assign(IncidentId incident, RoleDefinitionId role, UserId user, String note);

    /** @throws com.firebreak.common.ValidationException without a note */
    RoleAssignmentView handOver(IncidentId incident, RoleDefinitionId role, UserId to, String note);

    /** @throws com.firebreak.common.ConflictException for the IC of an open incident */
    void unassign(IncidentId incident, RoleDefinitionId role);
}
