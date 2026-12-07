package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.ApiKeyAuthenticator;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.internal.access.AccessPolicyImpl;
import com.firebreak.admin.internal.auth.SessionService;
import com.firebreak.common.Actor;
import com.firebreak.common.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * Authentication and authorisation of admin requests, in one place. The caller is a signed-in user (session token)
 * or an API key ({@code Authorization: Bearer fbk_...}); {@link #require} asks {@link AccessPolicy}, so the role is
 * resolved the same cached way as for every other module.
 */
@Component
public class AdminSecurity {

    private final SessionService sessions;
    private final ApiKeyAuthenticator apiKeys;
    private final AccessPolicyImpl access;

    AdminSecurity(SessionService sessions, ApiKeyAuthenticator apiKeys, AccessPolicyImpl access) {
        this.sessions = sessions;
        this.apiKeys = apiKeys;
        this.access = access;
    }

    static String bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = header.substring(7).strip();
        return token.isEmpty() ? null : token;
    }

    /** The single authorisation check for admin endpoints. @throws com.firebreak.common.ForbiddenException */
    public void require(Caller caller, Capability capability) {
        access.require(caller.org(), caller.actor(), capability);
    }

    /** @throws UnauthorizedException when there is no valid session or API key */
    public Caller authenticate(HttpServletRequest request) {
        String token = bearer(request);
        if (token == null) {
            throw new UnauthorizedException("Sign in to continue");
        }
        if (token.startsWith("fbk_")) {
            var p = apiKeys.authenticate(token).orElseThrow(() -> new UnauthorizedException("Sign in to continue"));
            return new Caller(p.orgId(), new Actor.IntegrationActor(AccessPolicyImpl.API_KEY_ACTOR_PREFIX + p.apiKeyId().value()),
                    p.role(), null, null, false);
        }
        var s = sessions.authenticate(token).orElseThrow(() -> new UnauthorizedException("Sign in to continue"));
        return new Caller(s.org(), new Actor.UserActor(s.user()), s.role(), s.user(), token, s.enrolmentOnly());
    }
}
