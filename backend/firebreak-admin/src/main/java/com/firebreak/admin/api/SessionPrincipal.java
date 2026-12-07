package com.firebreak.admin.api;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Objects;

/**
 * The identity behind a valid session token (local login or one-time sign-in link). {@code enrolmentOnly} marks an
 * Admin session that may only enrol TOTP until enrolment is done.
 */
public record SessionPrincipal(OrgId orgId, UserId userId, OrgRole role, boolean enrolmentOnly) {

    public SessionPrincipal {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
    }
}
