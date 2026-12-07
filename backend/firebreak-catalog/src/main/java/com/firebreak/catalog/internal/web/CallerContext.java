package com.firebreak.catalog.internal.web;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UnauthorizedException;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The tenant and actor of the current request, taken from the {@link RequestContext} that firebreak-app provides.
 * The lookup is lazy so the module also starts (and answers 401) where no context is wired.
 */
@Component
class CallerContext {

    private final ObjectProvider<RequestContext> context;

    CallerContext(ObjectProvider<RequestContext> context) {
        this.context = context;
    }

    private RequestContext current() {
        RequestContext c = context.getIfAvailable();
        if (c == null || c.orgId() == null || c.actor() == null) {
            throw new UnauthorizedException("Sign in to continue");
        }
        return c;
    }

    OrgId org() {
        return current().orgId();
    }

    Actor actor() {
        return current().actor();
    }

    /** Parses an {@code If-Match} header: a version number, optionally quoted or weak. */
    static long ifMatch(String header) {
        if (header == null || header.isBlank()) {
            throw new PreconditionRequiredException("Send the current version in an If-Match header");
        }
        String v = header.trim();
        if (v.startsWith("W/")) {
            v = v.substring(2);
        }
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            v = v.substring(1, v.length() - 1);
        }
        try {
            long n = Long.parseLong(v);
            if (n < 0) {
                throw new NumberFormatException();
            }
            return n;
        } catch (NumberFormatException e) {
            throw new com.firebreak.common.ValidationException("Invalid request", List.of("If-Match: must be a version number"));
        }
    }
}
