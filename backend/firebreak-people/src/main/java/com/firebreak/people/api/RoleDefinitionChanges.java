package com.firebreak.people.api;

/** Edits of a role. A null field is left as it is; the key may only repeat the current key (the IC key is fixed). */
public record RoleDefinitionChanges(String key, String name, String description, Integer sortOrder) {
}
