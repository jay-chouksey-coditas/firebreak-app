package com.firebreak.people.api;

import com.firebreak.common.OrgId;

/** An incident role of one organisation (FR-PPL-01). The checklist link lives in {@code actions}, keyed by id. */
public record RoleDefinition(RoleDefinitionId id, OrgId orgId, String key, String name, String description, boolean builtIn,
        int sortOrder, boolean archived) {
}
