package com.firebreak.app.security;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import java.util.List;
import java.util.Objects;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * The authenticated caller: tenant, actor, how they authenticated and their org role. The raw credential is never
 * kept. {@code enrolmentOnly} is an Admin session that may only enrol TOTP.
 */
public final class FirebreakAuthentication extends AbstractAuthenticationToken {

    private final OrgId orgId;
    private final Actor actor;
    private final AuthMethod method;
    private final OrgRole role;
    private final boolean enrolmentOnly;

    public FirebreakAuthentication(OrgId orgId, Actor actor, AuthMethod method, OrgRole role, boolean enrolmentOnly) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + Objects.requireNonNull(role, "role").name())));
        this.orgId = Objects.requireNonNull(orgId, "orgId");
        this.actor = Objects.requireNonNull(actor, "actor");
        this.method = Objects.requireNonNull(method, "method");
        this.role = role;
        this.enrolmentOnly = enrolmentOnly;
        setAuthenticated(true);
    }

    public OrgId orgId() {
        return orgId;
    }

    public Actor actor() {
        return actor;
    }

    public AuthMethod method() {
        return method;
    }

    public OrgRole role() {
        return role;
    }

    public boolean enrolmentOnly() {
        return enrolmentOnly;
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return actor;
    }
}
