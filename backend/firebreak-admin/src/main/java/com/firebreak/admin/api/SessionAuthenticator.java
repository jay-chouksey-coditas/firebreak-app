package com.firebreak.admin.api;

import java.util.Optional;

/**
 * Called by app to build the RequestContext of a session request. Sessions come from local login and from one-time
 * sign-in links; both are opaque bearer tokens issued by admin.
 */
public interface SessionAuthenticator {

    /** Empty for unknown, expired or revoked tokens, and when the user is no longer active. */
    Optional<SessionPrincipal> authenticate(String rawToken);
}
