package com.firebreak.admin.api;

import java.util.Optional;

/** Called by app to build the RequestContext of an API-key request. */
public interface ApiKeyAuthenticator {

    /** Empty for unknown, revoked or expired keys. */
    Optional<ApiKeyPrincipal> authenticate(String rawKey);
}
