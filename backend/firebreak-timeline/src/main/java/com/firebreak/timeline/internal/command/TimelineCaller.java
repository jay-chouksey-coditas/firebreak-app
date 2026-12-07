package com.firebreak.timeline.internal.command;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The tenant and actor of the current request, from the RequestContext that firebreak-app provides. The lookup is lazy so
 * the module also starts where no context is wired; without one a call is unauthorised. Event listeners run without a
 * request and carry the organisation and actor of their event instead.
 */
@Component
public class TimelineCaller {

    private final ObjectProvider<RequestContext> context;

    public TimelineCaller(ObjectProvider<RequestContext> context) {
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

    /** False where there is no authenticated request. */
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

    public Optional<UserId> user() {
        return actor() instanceof Actor.UserActor u ? Optional.of(u.userId()) : Optional.empty();
    }
}
