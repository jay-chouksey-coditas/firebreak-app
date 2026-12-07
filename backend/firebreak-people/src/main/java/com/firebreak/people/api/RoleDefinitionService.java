package com.firebreak.people.api;

import com.firebreak.common.OrgId;
import java.util.List;

/** Incident role definitions (FR-PPL-01, FR-ADM-01). Writes need an Admin; the four built-ins are seeded on first access. */
public interface RoleDefinitionService {

    /** Ordered by sortOrder; seeds the built-ins on first access. */
    List<RoleDefinition> list(OrgId org, boolean includeArchived);

    /** @throws com.firebreak.common.ConflictException when the key already exists in the organisation */
    RoleDefinition create(OrgId org, NewRoleDefinition def);

    RoleDefinition update(RoleDefinitionId id, RoleDefinitionChanges changes);

    /** @throws com.firebreak.common.ConflictException for a built-in role; archiving twice changes nothing */
    void archive(RoleDefinitionId id);
}
