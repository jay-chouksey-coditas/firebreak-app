package com.firebreak.admin.api;

/**
 * What an actor may do in an organisation (specs 3.5). Per-incident restriction is applied on top by
 * {@code incident.api.IncidentAccess}.
 */
public enum Capability {
    VIEW_INCIDENTS,
    SUBSCRIBE,
    DECLARE_INCIDENT,
    ACT_IN_INCIDENT,
    EDIT_PIR,
    VIEW_REPORTS,
    MANAGE_CATALOG,
    EDIT_OWNED_SERVICE_LINKS,
    CONFIGURE_ORG,
    MANAGE_USERS_TEAMS,
    MANAGE_SEATS_PLAN,
    MANAGE_API_KEYS,
    MANAGE_INTEGRATIONS,
    MANAGE_SSO_SCIM,
    VIEW_AUDIT_LOG,
    EDIT_OWN_PROFILE
}
