package com.firebreak.people.internal;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The tenant and actor of the current request, from the RequestContext that firebreak-app provides. The lookup is lazy
 * so the module also starts where no context is wired; without one a call is unauthorised. Event listeners, the
 * escalation sweeper and token acknowledgements run without a request: they use the explicit-organisation methods.
 */
@Component("peopleCaller")
public class Caller {

    public static final Actor SYSTEM = new Actor.SystemActor("people");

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

    /** The actor of the request, or the people system actor outside a request. */
    public Actor actorOrSystem() {
        return present() ? actor() : SYSTEM;
    }

    public Optional<UserId> user() {
        return present() && actor() instanceof Actor.UserActor u ? Optional.of(u.userId()) : Optional.empty();
    }
}
