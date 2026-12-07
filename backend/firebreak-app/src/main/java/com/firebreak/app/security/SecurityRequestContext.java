package com.firebreak.app.security;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The one {@link RequestContext} implementation (decision K2): tenant and actor of the authenticated request, read
 * from the {@link FirebreakAuthentication} the security chain set. The context is per thread, so concurrent requests
 * never see each other's caller. Outside an authenticated request it fails loudly instead of returning a null tenant.
 * Event listeners must use the actor carried on the event, not this class (gap G4).
 */
@Component
public class SecurityRequestContext implements RequestContext {

    @Override
    public OrgId orgId() {
        return current().orgId();
    }

    @Override
    public Actor actor() {
        return current().actor();
    }

    private static FirebreakAuthentication current() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof FirebreakAuthentication f && f.isAuthenticated()) {
            return f;
        }
        throw new IllegalStateException("No request context");
    }
}
