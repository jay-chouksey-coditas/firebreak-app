package com.firebreak.app.security;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.json.JsonMapper;

/**
 * The security filter chain (NFR-06/07/08, decisions B1, A7). Authentication only; what an authenticated caller may do
 * is decided by {@code admin.api} (org role) and {@code incident.api} (restricted incidents).
 *
 * <ul>
 *   <li>Credentials: {@code Authorization: Bearer} only, an API key or a session token (local login or one-time link),
 *       both issued by admin. There are no cookies, so there is no ambient credential and CSRF protection has nothing
 *       to protect: it is off, deliberately.
 *   <li>{@code /api/v1/**} needs an authenticated caller, except admin's own sign-in endpoints ({@link #PUBLIC}).
 *       Admin's access interceptor still checks each admin endpoint's role on top of this.
 *   <li>{@code /actuator/health/**} is open; metrics and Prometheus only from the internal network; nothing else is
 *       exposed (the actuator exposure list decides, so other actuator paths are 404).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfig {

    /** Endpoints marked {@code @Public} (admin sign-in, people acknowledgement link), as (method, path). A test checks this list against admin's annotations. */
    public static final List<Endpoint> PUBLIC = List.of(
            new Endpoint(HttpMethod.POST, "/api/v1/orgs"),
            new Endpoint(HttpMethod.POST, "/api/v1/auth/login"),
            new Endpoint(HttpMethod.POST, "/api/v1/auth/password-reset"),
            new Endpoint(HttpMethod.POST, "/api/v1/auth/password-reset/confirm"),
            new Endpoint(HttpMethod.POST, "/api/v1/auth/invite/accept"),
            new Endpoint(HttpMethod.POST, "/api/v1/auth/login-link"),
            new Endpoint(HttpMethod.GET, "/api/v1/auth/login-link/*"),
            // people: one-tap acknowledgement link; the signed token in the query is the credential
            new Endpoint(HttpMethod.POST, "/api/v1/pages/*/ack"));

    public record Endpoint(HttpMethod method, String pattern) {}

    static final String ENROLMENT_REQUIRED = "TOTP_ENROLMENT_REQUIRED";
    private static final String ENROLMENT_ALLOWED_PREFIX = "/api/v1/auth/";

    @Bean
    ApiErrorWriter apiErrorWriter(JsonMapper mapper) {
        return new ApiErrorWriter(mapper);
    }

    @Bean
    InternalNetworkMatcher internalNetworkMatcher(
            @Value("${firebreak.security.internal-cidrs:127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16}")
            List<String> cidrs) {
        return new InternalNetworkMatcher(cidrs);
    }

    /** Sign-in happens in admin, not through Spring Security, so there is nothing to authenticate here; this also stops Boot creating a default user. */
    @Bean
    AuthenticationManager authenticationManager() {
        return authentication -> {
            throw new AuthenticationServiceException("Authentication is done by the bearer filter");
        };
    }

    @Bean
    SecurityFilterChain firebreakSecurityFilterChain(HttpSecurity http, BearerCredentials credentials,
            ApiErrorWriter errors, InternalNetworkMatcher internal) throws Exception {
        AuthenticationEntryPoint entryPoint = (request, response, e) ->
                errors.write(response, 401, "UNAUTHORIZED", "Sign in to continue");
        AccessDeniedHandler denied = (request, response, e) -> {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            if (a instanceof FirebreakAuthentication f && f.enrolmentOnly()) {
                errors.write(response, 403, ENROLMENT_REQUIRED, "Set up your authenticator app to continue");
            } else {
                errors.write(response, 403, "FORBIDDEN", "Access denied");
            }
        };

        http
                .csrf(AbstractHttpConfigurer::disable) // bearer tokens only, no cookies: see class comment
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .frameOptions(f -> f.deny())
                        .httpStrictTransportSecurity(hsts -> hsts
                                .requestMatcher(request -> true).includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(denied))
                .addFilterBefore(new InternalOnlyFilter(internal, errors), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new BearerAuthenticationFilter(credentials, errors),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> {
                    // Async dispatch (the end of a stream) re-enters the chain with no credentials; the request was
                    // already authorised on its first dispatch.
                    a.dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll();
                    for (Endpoint p : PUBLIC) {
                        a.requestMatchers(p.method(), p.pattern()).permitAll();
                    }
                    a.requestMatchers("/api/v1/**").access((auth, ctx) -> {
                        Authentication current = auth.get();
                        if (!(current instanceof FirebreakAuthentication f) || !f.isAuthenticated()) {
                            return new AuthorizationDecision(false);
                        }
                        boolean enrolmentOk = !f.enrolmentOnly()
                                || ctx.getRequest().getRequestURI().startsWith(ENROLMENT_ALLOWED_PREFIX);
                        return new AuthorizationDecision(enrolmentOk);
                    });
                    // Health, metrics (internal-only filter above), unknown routes: the app answers (or 404s) itself.
                    a.anyRequest().permitAll();
                });
        return http.build();
    }
}
