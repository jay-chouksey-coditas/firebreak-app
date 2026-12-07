package com.firebreak.admin.internal.auth;

import com.firebreak.admin.internal.user.InviteLinks;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Invite links carry a single-use token (60 minutes, G-31); the invitee sets a password with it. */
@Component
class TokenInviteLinks implements InviteLinks {

    static final Duration TTL = Duration.ofMinutes(60);

    private final AuthTokens tokens;
    private final String baseUrl;

    TokenInviteLinks(AuthTokens tokens, @Value("${firebreak.base-url:http://localhost:5173}") String baseUrl) {
        this.tokens = tokens;
        this.baseUrl = baseUrl;
    }

    @Override
    public URI forInvite(OrgId org, UserId user) {
        return URI.create(baseUrl + "/accept-invite?token=" + tokens.issue(org, user, AuthTokens.Purpose.INVITE, TTL));
    }
}
