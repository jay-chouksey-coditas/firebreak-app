package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;

/**
 * Who is making an admin request, resolved once per request by {@link AdminAccessInterceptor}. {@code userId} and
 * {@code sessionToken} are null for an API-key caller; {@code enrolmentOnly} marks an Admin session that may only
 * enrol TOTP.
 */
public record Caller(OrgId org, Actor actor, OrgRole role, UserId userId, String sessionToken, boolean enrolmentOnly) {

    static final String ATTRIBUTE = Caller.class.getName();

    /** The user behind the request. @throws com.firebreak.common.ForbiddenException for an API-key caller */
    public UserId requireUser() {
        if (userId == null) {
            throw new com.firebreak.common.ForbiddenException("This needs a signed-in user, not an API key");
        }
        return userId;
    }
}
