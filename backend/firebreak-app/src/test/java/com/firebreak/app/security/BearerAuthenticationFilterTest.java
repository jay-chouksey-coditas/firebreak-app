package com.firebreak.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.ApiKeyAuthenticator;
import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.ApiKeyPrincipal;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.SessionAuthenticator;
import com.firebreak.admin.api.SessionPrincipal;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

/** TC-APP-AUTH-003, 021..023, 040: bearer parsing, API key and session resolution, no mixed identity. */
class BearerAuthenticationFilterTest {

    private static final OrgId ORG_A = new OrgId(UUID.randomUUID());
    private static final OrgId ORG_B = new OrgId(UUID.randomUUID());
    private static final ApiKeyId KEY = new ApiKeyId(UUID.randomUUID());
    private static final UserId USER = new UserId(UUID.randomUUID());

    private final ApiKeyAuthenticator keys = raw -> raw.equals("fbk_good")
            ? Optional.of(new ApiKeyPrincipal(ORG_B, KEY, OrgRole.RESPONDER)) : Optional.empty();
    private final SessionAuthenticator sessionAuth = raw -> raw.equals("session-good")
            ? Optional.of(new SessionPrincipal(ORG_A, USER, OrgRole.VIEWER, false)) : Optional.empty();
    private final BearerAuthenticationFilter filter =
            new BearerAuthenticationFilter(new BearerCredentials(keys, sessionAuth), new ApiErrorWriter(JsonMapper.builder().build()));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** The authentication the filter put in place for the downstream chain, or null. */
    private FirebreakAuthentication run(String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/services");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        SecurityContextHolder.clearContext();
        Authentication[] seen = new Authentication[1];
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seen[0] = SecurityContextHolder.getContext().getAuthentication();
            }
        });
        return seen[0] instanceof FirebreakAuthentication f ? f : null;
    }

    @Test
    void validApiKeyBecomesAnIntegrationActorOfItsOrg() throws Exception {
        FirebreakAuthentication a = run("Bearer fbk_good");

        assertThat(a.orgId()).isEqualTo(ORG_B);
        assertThat(a.actor()).isEqualTo(new Actor.IntegrationActor("api-key:" + KEY.value()));
        assertThat(a.method()).isEqualTo(AuthMethod.API_KEY);
        assertThat(a.getCredentials()).isNull();
    }

    @Test
    void validSessionBecomesAUserActor() throws Exception {
        FirebreakAuthentication a = run("bearer session-good");

        assertThat(a.orgId()).isEqualTo(ORG_A);
        assertThat(a.actor()).isEqualTo(new Actor.UserActor(USER));
        assertThat(a.method()).isEqualTo(AuthMethod.SESSION);
        assertThat(a.role()).isEqualTo(OrgRole.VIEWER);
    }

    @Test
    void malformedUnknownAndWrongSchemeHeadersAuthenticateNobody() throws Exception {
        for (String header : new String[] {null, "", "Bearer", "Bearer ", "Basic xyz", "Bearer a b", "Bearer  fbk_good",
                "Bearer fbk_unknown", "Bearer nope", "fbk_good", "Token fbk_good"}) {
            assertThat(run(header)).as(String.valueOf(header)).isNull();
        }
    }

    @Test
    void anInvalidTokenNeverFallsBackToAnyOtherCredential() throws Exception {
        // gap G1: the Authorization header alone decides; a bad one means anonymous, never a mixed identity
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/services");
        request.addHeader("Authorization", "Bearer nope");
        request.setCookies(new jakarta.servlet.http.Cookie("SESSION", "session-good"));
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void aFailingBackendAnswers503NotAnonymous() throws Exception {
        BearerAuthenticationFilter broken = new BearerAuthenticationFilter(new BearerCredentials(
                raw -> { throw new IllegalStateException("db down"); }, sessionAuth),
                new ApiErrorWriter(JsonMapper.builder().build()));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/services");
        request.addHeader("Authorization", "Bearer fbk_x");
        MockHttpServletResponse response = new MockHttpServletResponse();

        broken.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("SERVICE_UNAVAILABLE").doesNotContain("db down");
    }
}
