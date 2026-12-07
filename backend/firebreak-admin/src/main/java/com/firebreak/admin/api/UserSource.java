package com.firebreak.admin.api;

/** How a user came to exist. */
public enum UserSource {
    MANUAL,
    SCIM,
    SSO_JIT,
    PAGED_PROVISIONAL
}
