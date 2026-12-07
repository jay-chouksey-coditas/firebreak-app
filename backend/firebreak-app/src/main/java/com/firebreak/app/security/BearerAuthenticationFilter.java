package com.firebreak.app.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Turns {@code Authorization: Bearer <token>} into a {@link FirebreakAuthentication}. Admin issues two kinds of bearer
 * token: API keys ({@code fbk_...}) and session tokens from local login and one-time links; see {@link BearerCredentials}.
 *
 * <p>Precedence (gap G1): the {@code Authorization} header is the only credential the API reads, so a request can never
 * be authenticated as a mix of two identities. A bad, unknown, expired or malformed token authenticates nobody, and the
 * chain answers 401 for any endpoint that is not public; every failure looks the same to the caller.
 */
final class BearerAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(BearerAuthenticationFilter.class);

    private final BearerCredentials credentials;
    private final ApiErrorWriter errors;

    BearerAuthenticationFilter(BearerCredentials credentials, ApiErrorWriter errors) {
        this.credentials = credentials;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<FirebreakAuthentication> authentication;
        try {
            authentication = credentials.resolve(request.getHeader("Authorization"));
        } catch (RuntimeException e) {
            LOG.error("Authentication backend failed", e);
            errors.write(response, 503, "SERVICE_UNAVAILABLE", "Service temporarily unavailable");
            return;
        }
        authentication.ifPresent(a -> {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(a);
            SecurityContextHolder.setContext(context);
        });
        chain.doFilter(request, response);
    }
}
