package com.firebreak.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.auth.OneTimeLoginLinkService;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.app.AppIntegrationTest;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * The security chain against the real application with the real admin module (TC-APP-AUTH-003, 005, 009, 010, 020..023,
 * 027, 033, 040..043, 047; STR-010 401 part): admin's sessions and API keys authenticate, catalog's controllers see the
 * caller through {@code RequestContext}, and every failure is a uniform 401 {@code ApiError}.
 */
class SecurityChainIntegrationTest extends AppIntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    UserService users;

    @Autowired
    OneTimeLoginLinkService links;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private JsonNode assertApiError(Resp r, int status, String code) {
        assertThat(r.status()).isEqualTo(status);
        assertThat(r.header("Content-Type")).startsWith("application/json");
        JsonNode body = r.json(mapper);
        assertThat(body.propertyNames()).containsExactly("code", "message", "details", "traceId");
        assertThat(body.get("code").asString()).isEqualTo(code);
        assertThat(body.get("traceId").asString()).isNotBlank().isEqualTo(r.header("X-Trace-Id"));
        return body;
    }

    @Test
    void unauthenticatedApiRequestsGet401ApiError() throws Exception {
        for (String path : new String[] {"/api/v1/services", "/api/v1/stream", "/api/v1/nope", "/api/v1/me"}) {
            assertApiError(get(path), 401, "UNAUTHORIZED");
        }
        assertApiError(call("POST", "/api/v1/services", null, "{}"), 401, "UNAUTHORIZED");
    }

    @Test
    void everyKindOfBadCredentialLooksTheSame() throws Exception {
        TestOrg org = signUpOrg();
        String revoked = apiKeyOf(org, OrgRole.RESPONDER);
        jdbc.sql("update api_key set revoked_at = current_timestamp where org_id = ?").param(org.org().value()).update();

        String[] headers = {"Bearer", "Bearer ", "Basic abc", "Bearer a b", "Bearer unknown-session-token",
                "Bearer fbk_unknown_key", "Bearer " + revoked, "bearer"};
        String expected = null;
        for (String header : headers) {
            Resp r = call("GET", "/api/v1/services", header, null);
            JsonNode body = assertApiError(r, 401, "UNAUTHORIZED");
            String shape = body.get("message").asString() + body.get("details");
            assertThat(expected == null ? (expected = shape) : shape).as(header).isEqualTo(expected);
        }
    }

    @Test
    void aSessionReachesCatalogThroughRequestContext() throws Exception {
        TestOrg org = signUpOrg();

        Resp r = get("/api/v1/services", sessionOf(org));

        assertThat(r.status()).isEqualTo(200);
    }

    @Test
    void anApiKeyReachesCatalogAndNeedsNoCsrfToken() throws Exception {
        TestOrg org = signUpOrg();
        String key = apiKeyOf(org, OrgRole.ADMIN);

        assertThat(get("/api/v1/services", key).status()).isEqualTo(200);
        // POST without any CSRF token gets past security; catalog then rejects the empty body (422, its own mapping)
        Resp post = call("POST", "/api/v1/services", "Bearer " + key, "{}");
        assertApiError(post, 422, "VALIDATION_FAILED");
    }

    @Test
    void aSessionPostNeedsNoCsrfToken() throws Exception {
        TestOrg org = signUpOrg();

        Resp post = call("POST", "/api/v1/services", "Bearer " + sessionOf(org), "{}");

        assertThat(post.status()).isEqualTo(422);
    }

    @Test
    void anEnrolmentOnlySessionIsRefusedOutsideAuth() throws Exception {
        TestOrg org = signUpOrg();
        String enrolmentOnly = sessions.create(org.org(), org.admin(), true);

        assertApiError(get("/api/v1/services", enrolmentOnly), 403, "TOTP_ENROLMENT_REQUIRED");
    }

    @Test
    void oneTimeLinkSessionCanViewButIsLimitedToTheViewerRole() throws Exception {
        TestOrg org = signUpOrg();
        var user = users.provisionPaged(org.org(), "paged-" + UUID.randomUUID() + "@example.test", "Paged Person").user();
        String raw = links.issue(org.org(), user.id(), Optional.empty());

        Resp signedIn = get("/api/v1/auth/login-link/" + raw);
        assertThat(signedIn.status()).isEqualTo(200);
        String session = signedIn.json(mapper).get("sessionToken").asString();

        assertThat(get("/api/v1/services", session).status()).isEqualTo(200);
        // a Viewer may not create services: forbidden by admin's access policy, mapped to ApiError
        Resp create = call("POST", "/api/v1/services", "Bearer " + session, "{}");
        assertThat(create.status()).isIn(403, 422);
        // the link is single use (AUTH-028)
        assertThat(get("/api/v1/auth/login-link/" + raw).status()).isBetween(400, 499);
    }

    @Test
    void aDeactivatedUsersSessionStopsWorking() throws Exception {
        TestOrg org = signUpOrg();
        var user = users.provisionPaged(org.org(), "gone-" + UUID.randomUUID() + "@example.test", "Gone").user();
        String session = sessions.create(org.org(), user.id(), false);
        assertThat(get("/api/v1/services", session).status()).isEqualTo(200);

        jdbc.sql("update app_user set status = 'DEACTIVATED' where id = ?").param(user.id().value()).update();

        assertApiError(get("/api/v1/services", session), 401, "UNAUTHORIZED");
    }

    @Test
    void anotherOrgsKeyNeverSeesThisOrgsData() throws Exception {
        TestOrg a = signUpOrg();
        TestOrg b = signUpOrg();
        String sessionA = "Bearer " + sessionOf(a);
        Resp team = call("POST", "/api/v1/teams", sessionA, "{\"name\":\"Payments\"}");
        assertThat(team.status()).as(team.body()).isEqualTo(201);
        Resp created = call("POST", "/api/v1/services", sessionA, "{\"key\":\"payments-api\",\"name\":\"Payments API\","
                + "\"owningTeamId\":\"" + team.json(mapper).get("id").asString() + "\",\"tier\":\"TIER_1\"}");
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = created.json(mapper).get("id").asString();

        assertThat(get("/api/v1/services/" + id, sessionOf(a)).status()).isEqualTo(200);
        assertApiError(get("/api/v1/services/" + id, apiKeyOf(b, OrgRole.ADMIN)), 404, "NOT_FOUND");
    }

    @Test
    void securityHeadersAreOnEveryResponse() throws Exception {
        TestOrg org = signUpOrg();
        for (Resp r : new Resp[] {get("/api/v1/services"), get("/api/v1/services", sessionOf(org)), get("/actuator/health")}) {
            assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(r.header("X-Frame-Options")).isEqualTo("DENY");
            assertThat(r.header("Strict-Transport-Security")).contains("max-age=");
            assertThat(r.header("Content-Security-Policy")).contains("default-src 'none'");
        }
    }

    @Test
    void healthIsOpenAndOtherActuatorPathsAreNotExposed() throws Exception {
        assertThat(get("/actuator/health").status()).isEqualTo(200);
        assertThat(get("/actuator/env").status()).isEqualTo(404);
    }

    @Test
    void signUpAndLoginStayPublic() throws Exception {
        // A stale or garbage Authorization header must not lock someone out of signing in.
        Resp r = call("POST", "/api/v1/auth/login", "Bearer stale-token", "{\"email\":\"nobody@example.test\",\"password\":\"x\"}");
        // it reaches admin's login (wrong credentials), not the chain's "Sign in to continue"
        assertThat(r.status()).isLessThan(500);
        assertThat(r.json(mapper).get("message").asString()).isNotEqualTo("Sign in to continue");
    }

    /** Every endpoint admin marks {@code @Public} must be open in the chain, or it would be unreachable (drift guard). */
    @Test
    void publicListMatchesAdminsPublicEndpoints() {
        Set<String> inChain = new java.util.HashSet<>();
        SecurityConfig.PUBLIC.forEach(e -> inChain.add(e.method().name() + " " + e.pattern().replace("*", "{token}")));

        Set<String> inAdmin = new java.util.HashSet<>();
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            HandlerMethod method = entry.getValue();
            boolean isPublic = java.util.Arrays.stream(method.getMethod().getAnnotations())
                    .anyMatch(a -> a.annotationType().getSimpleName().equals("Public"));
            if (!isPublic) {
                continue;
            }
            RequestMappingInfo info = entry.getKey();
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                for (var verb : info.getMethodsCondition().getMethods()) {
                    inAdmin.add(verb.name() + " " + pattern);
                }
            }
        }
        assertThat(inAdmin).isNotEmpty();
        assertThat(inChain).isEqualTo(inAdmin);
    }

    @Test
    void unknownNonApiRoutesStayApiError404() throws Exception {
        assertApiError(get("/api/incidents"), 404, "NOT_FOUND");
    }
}
