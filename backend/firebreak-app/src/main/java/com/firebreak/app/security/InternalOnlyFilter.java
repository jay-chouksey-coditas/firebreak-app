package com.firebreak.app.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/** Metrics endpoints answer only to the internal network (NFR-12), whatever credentials the request carries. */
final class InternalOnlyFilter extends OncePerRequestFilter {

    private final InternalNetworkMatcher internal;
    private final ApiErrorWriter errors;

    InternalOnlyFilter(InternalNetworkMatcher internal, ApiErrorWriter errors) {
        this.internal = internal;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !(path.equals("/actuator/prometheus") || path.equals("/actuator/metrics")
                || path.startsWith("/actuator/metrics/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!internal.matches(request)) {
            errors.write(response, 403, "FORBIDDEN", "Access denied");
            return;
        }
        chain.doFilter(request, response);
    }
}
