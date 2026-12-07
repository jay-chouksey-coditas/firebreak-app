package com.firebreak.app.security;

import com.firebreak.admin.api.ApiKeyAuthenticator;
import com.firebreak.admin.api.SessionAuthenticator;
import com.firebreak.common.Actor;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Resolves an {@code Authorization} header to a caller. Admin issues two kinds of bearer token: API keys
 * ({@code fbk_...}, checked by {@link ApiKeyAuthenticator}) and session tokens from local login and one-time links
 * (checked by {@link SessionAuthenticator}, which also rechecks that the user is still active). Used by the request
 * filter and, to re-check a long-lived stream connection, by the stream.
 */
@Component
public class BearerCredentials {

    static final String API_KEY_PREFIX = "fbk_";
    /** Same prefix admin uses to resolve the key actor in its access policy. */
    static final String API_KEY_ACTOR_PREFIX = "api-key:";

    private final ApiKeyAuthenticator apiKeys;
    private final SessionAuthenticator sessions;

    BearerCredentials(ApiKeyAuthenticator apiKeys, SessionAuthenticator sessions) {
        this.apiKeys = apiKeys;
        this.sessions = sessions;
    }

    /** The token of a well-formed {@code Bearer <token>} header: exactly two parts, scheme case-insensitive. */
    static Optional<String> bearerToken(String header) {
        if (header == null) {
            return Optional.empty();
        }
        String[] parts = header.split(" ", -1);
        if (parts.length != 2 || !parts[0].equalsIgnoreCase("Bearer") || parts[1].isBlank()) {
            return Optional.empty();
        }
        return Optional.of(parts[1]);
    }

    /** Empty for a missing, malformed, unknown, expired or revoked credential: all look the same. */
    public Optional<FirebreakAuthentication> resolve(String authorizationHeader) {
        return bearerToken(authorizationHeader).flatMap(this::authenticate);
    }

    private Optional<FirebreakAuthentication> authenticate(String token) {
        if (token.startsWith(API_KEY_PREFIX)) {
            return apiKeys.authenticate(token).map(p -> new FirebreakAuthentication(p.orgId(),
                    new Actor.IntegrationActor(API_KEY_ACTOR_PREFIX + p.apiKeyId().value()), AuthMethod.API_KEY,
                    p.role(), false));
        }
        return sessions.authenticate(token).map(p -> new FirebreakAuthentication(p.orgId(),
                new Actor.UserActor(p.userId()), AuthMethod.SESSION, p.role(), p.enrolmentOnly()));
    }
}
