package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.access.PermissionMatrix;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Table-driven over every admin endpoint, discovered from the handler mappings (not a hand-kept list), so a new
 * endpoint without an access rule, or with the wrong one, fails here (TC-ADM-RBAC-015/016, AC10).
 */
class AdminEndpointAuthorisationIT extends ApiIT {

    /** The only endpoints that may be called without signing in. Adding one is a deliberate decision. */
    private static final List<String> PUBLIC = List.of(
            "GET /api/v1/auth/login-link/{id}", "POST /api/v1/auth/invite/accept", "POST /api/v1/auth/login",
            "POST /api/v1/auth/login-link", "POST /api/v1/auth/password-reset",
            "POST /api/v1/auth/password-reset/confirm", "POST /api/v1/orgs");

    private record Endpoint(HttpMethod method, String url, HandlerMethod handler) {
        String key() {
            return method + " " + url.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "{id}");
        }
    }

    private List<Endpoint> endpoints() {
        var mapping = wac.getBean(RequestMappingHandlerMapping.class);
        List<Endpoint> out = new ArrayList<>();
        mapping.getHandlerMethods().forEach((info, handler) -> {
            if (!AdminAccessInterceptor.isAdminController(handler)) {
                return;
            }
            for (String pattern : patterns(info)) {
                for (var m : info.getMethodsCondition().getMethods()) {
                    out.add(new Endpoint(HttpMethod.valueOf(m.name()), pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString()), handler));
                }
            }
        });
        return out;
    }

    private static java.util.Set<String> patterns(RequestMappingInfo info) {
        return info.getPathPatternsCondition().getPatternValues();
    }

    private String body(Endpoint e) {
        return e.method() == HttpMethod.GET || e.method() == HttpMethod.DELETE ? null : "{}";
    }

    @Test
    void everyAdminEndpointStatesExactlyOneAccessRule() {
        var all = endpoints();
        assertThat(all).hasSizeGreaterThan(30);
        for (Endpoint e : all) {
            int rules = (e.handler().hasMethodAnnotation(Public.class) ? 1 : 0)
                    + (e.handler().hasMethodAnnotation(Authenticated.class) ? 1 : 0)
                    + (e.handler().hasMethodAnnotation(Requires.class) ? 1 : 0);
            assertThat(rules).as(e.key()).isEqualTo(1);
        }
    }

    @Test
    void theOnlyPublicEndpointsAreTheKnownOnes() {
        var actual = new TreeSet<String>();
        endpoints().stream().filter(e -> e.handler().hasMethodAnnotation(Public.class)).forEach(e -> actual.add(e.key()));
        assertThat(actual).containsExactlyElementsOf(new TreeSet<>(PUBLIC));
    }

    @Test
    void everyProtectedEndpointIs401WithoutCredentials() throws Exception {
        for (Endpoint e : endpoints()) {
            if (e.handler().hasMethodAnnotation(Public.class)) {
                continue;
            }
            int status = call(e.method(), e.url(), null, body(e)).andReturn().getResponse().getStatus();
            assertThat(status).as(e.key()).isEqualTo(401);
            int bad = call(e.method(), e.url(), "not-a-session", body(e)).andReturn().getResponse().getStatus();
            assertThat(bad).as(e.key() + " with a bad token").isEqualTo(401);
        }
    }

    @Test
    void capabilityEndpointsAre403ForRolesWithoutTheCapabilityAndNeverForThoseWith() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord responder = activeUser(admin, OrgRole.RESPONDER);
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        for (Endpoint e : endpoints()) {
            Requires requires = e.handler().getMethodAnnotation(Requires.class);
            if (requires == null) {
                continue;
            }
            for (UserRecord u : List.of(admin, responder, viewer)) {
                int status = call(e.method(), e.url(), sessionOf(u), body(e)).andReturn().getResponse().getStatus();
                boolean allowed = PermissionMatrix.allowed(u.role(), requires.value());
                if (allowed) {
                    assertThat(status).as(e.key() + " as " + u.role()).isNotIn(401, 403);
                } else {
                    assertThat(status).as(e.key() + " as " + u.role()).isEqualTo(403);
                }
            }
        }
    }

    @Test
    void adminOnlyEndpointsRefuseEveryNonAdminRole() throws Exception {
        UserRecord admin = signUpAdmin();
        List<UserRecord> others = List.of(activeUser(admin, OrgRole.RESPONDER), activeUser(admin, OrgRole.VIEWER));
        int checked = 0;
        for (Endpoint e : endpoints()) {
            Requires r = e.handler().getMethodAnnotation(Requires.class);
            if (r == null || !PermissionMatrix.allowed(OrgRole.ADMIN, r.value()) || PermissionMatrix.allowed(OrgRole.RESPONDER, r.value())) {
                continue;
            }
            for (UserRecord u : others) {
                assertThat(call(e.method(), e.url(), sessionOf(u), body(e)).andReturn().getResponse().getStatus())
                        .as(e.key() + " as " + u.role()).isEqualTo(403);
                checked++;
            }
        }
        assertThat(checked).isGreaterThan(30);
    }

    @Test
    void authenticatedEndpointsAcceptEveryRole() throws Exception {
        UserRecord admin = signUpAdmin();
        for (UserRecord u : List.of(admin, activeUser(admin, OrgRole.RESPONDER), activeUser(admin, OrgRole.VIEWER))) {
            for (Endpoint e : endpoints()) {
                if (!e.handler().hasMethodAnnotation(Authenticated.class)) {
                    continue;
                }
                int status = call(e.method(), e.url(), sessionOf(u), body(e)).andReturn().getResponse().getStatus();
                assertThat(status).as(e.key() + " as " + u.role()).isNotEqualTo(401);
            }
        }
    }

    @Test
    void anEnrolmentOnlySessionCanDoNothingButEnrol() throws Exception {
        UserRecord admin = signUpAdmin();
        for (Endpoint e : endpoints()) {
            if (e.handler().hasMethodAnnotation(Public.class)) {
                continue;
            }
            Authenticated a = e.handler().getMethodAnnotation(Authenticated.class);
            boolean allowed = a != null && a.enrolmentAllowed();
            int status = call(e.method(), e.url(), sessions.create(admin.orgId(), admin.id(), true), body(e)).andReturn().getResponse().getStatus();
            if (allowed) {
                assertThat(status).as(e.key()).isNotIn(401, 403);
            } else {
                assertThat(status).as(e.key()).isEqualTo(403);
            }
        }
    }
}
