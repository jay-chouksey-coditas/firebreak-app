package com.firebreak.incident.internal.service;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The tenant and actor of the current request, from the {@link RequestContext} that firebreak-app provides. The
 * lookup is lazy so the module also starts where no context is wired; without one a call is unauthorised.
 */
@Component
public class Caller {

    private final ObjectProvider<RequestContext> context;

    public Caller(ObjectProvider<RequestContext> context) {
        this.context = context;
    }

    private RequestContext current() {
        RequestContext c = context.getIfAvailable();
        if (c == null) {
            throw new UnauthorizedException("Sign in to continue");
        }
        try {
            if (c.orgId() == null || c.actor() == null) {
                throw new UnauthorizedException("Sign in to continue");
            }
        } catch (IllegalStateException e) {
            throw new UnauthorizedException("Sign in to continue");
        }
        return c;
    }

    /** False where there is no authenticated request, for example in an event listener or a scheduled job. */
    public boolean present() {
        try {
            current();
            return true;
        } catch (UnauthorizedException e) {
            return false;
        }
    }

    public OrgId org() {
        return current().orgId();
    }

    public Actor actor() {
        return current().actor();
    }

    /** The user behind the request; empty for an API key or a system component. */
    public Optional<UserId> user() {
        return actor() instanceof Actor.UserActor u ? Optional.of(u.userId()) : Optional.empty();
    }
}
