package com.firebreak.people.api;

/** A custom role to create. The key is derived from the name. */
public record NewRoleDefinition(String name, String description, Integer sortOrder) {
}
