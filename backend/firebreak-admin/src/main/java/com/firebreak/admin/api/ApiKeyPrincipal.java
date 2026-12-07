package com.firebreak.admin.api;

import com.firebreak.common.OrgId;
import java.util.Objects;

/** The identity behind a valid API key. A key never uses a seat, whatever its role. */
public record ApiKeyPrincipal(OrgId orgId, ApiKeyId apiKeyId, OrgRole role) {

    public ApiKeyPrincipal {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(apiKeyId, "apiKeyId");
        Objects.requireNonNull(role, "role");
    }
}
