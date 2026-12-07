package com.firebreak.admin.internal.web;

import com.firebreak.common.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * The single gate for admin endpoints. Every handler method in this package must say who may call it
 * ({@link Public}, {@link Authenticated} or {@link Requires}); a handler that says nothing is refused, so a new
 * endpoint can never ship unguarded.
 */
@Component
public class AdminAccessInterceptor implements HandlerInterceptor {

    public static final String UNGUARDED = "ENDPOINT_NOT_GUARDED";
    public static final String ENROLMENT_REQUIRED = "TOTP_ENROLMENT_REQUIRED";

    private final AdminSecurity security;

    AdminAccessInterceptor(AdminSecurity security) {
        this.security = security;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || !isAdminController(method)) {
            return true;
        }
        if (method.hasMethodAnnotation(Public.class)) {
            return true;
        }
        Requires requires = method.getMethodAnnotation(Requires.class);
        Authenticated authenticated = method.getMethodAnnotation(Authenticated.class);
        if (requires == null && authenticated == null) {
            throw ForbiddenException.withCode(UNGUARDED, "This endpoint has no access rule");
        }
        Caller caller = security.authenticate(request);
        if (caller.enrolmentOnly() && (authenticated == null || !authenticated.enrolmentAllowed())) {
            throw ForbiddenException.withCode(ENROLMENT_REQUIRED, "Set up your authenticator app to continue");
        }
        if (requires != null) {
            security.require(caller, requires.value());
        }
        request.setAttribute(Caller.ATTRIBUTE, caller);
        return true;
    }

    static boolean isAdminController(HandlerMethod method) {
        return method.getBeanType().getName().startsWith("com.firebreak.admin.internal.web.");
    }
}
