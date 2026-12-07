package com.firebreak.admin.internal.auth;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

class AuthApiIT extends ApiIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private String body(String email, String password, String code) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\""
                + (code == null ? "" : ",\"totpCode\":\"" + code + "\"") + "}";
    }

    private MvcResult login(String email, String password, String code) throws Exception {
        return mvc.perform(req(HttpMethod.POST, "/api/v1/auth/login", null, body(email, password, code))).andReturn();
    }

    private String field(MvcResult r, String name) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString()).path(name).asString();
    }

    @Test
    void loginReturnsASessionThatLogoutEnds() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        MvcResult r = login(u.email(), PASSWORD, null);
        org.assertj.core.api.Assertions.assertThat(r.getResponse().getStatus()).isEqualTo(200);
        org.assertj.core.api.Assertions.assertThat(field(r, "status")).isEqualTo("SESSION");
        String token = field(r, "sessionToken");

        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/logout", token, null)).andExpect(status().isNoContent());
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/logout", token, null)).andExpect(status().isUnauthorized());
    }

    @Test
    void badCredentialsAreAll401WithTheSameBody() throws Exception {
        UserRecord admin = signUpAdmin();
        MvcResult wrong = login(admin.email(), "not the password", null);
        MvcResult unknown = login("nobody@acme.io", PASSWORD, null);
        org.assertj.core.api.Assertions.assertThat(wrong.getResponse().getStatus()).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(wrong.getResponse().getContentAsString())
                .isEqualTo(unknown.getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(field(wrong, "code")).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void protectedEndpointsNeedAValidSession() throws Exception {
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/logout", null, null)).andExpect(status().isUnauthorized());
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/logout", "garbage", null)).andExpect(status().isUnauthorized());
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/enroll", null, null)).andExpect(status().isUnauthorized());
    }

    @Test
    void anAdminMustEnrolTotpBeforeTheSessionIsUsable() throws Exception {
        UserRecord admin = signUpAdmin();
        MvcResult r = login(admin.email(), PASSWORD, null);
        org.assertj.core.api.Assertions.assertThat(field(r, "status")).isEqualTo("ENROLMENT_REQUIRED");
        String token = field(r, "sessionToken");

        // anything but enrolment is refused until TOTP is set up
        mvc.perform(req(HttpMethod.DELETE, "/api/v1/auth/totp", token, null))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TOTP_ENROLMENT_REQUIRED"));

        MvcResult enrol = mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/enroll", token, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.otpauthUri").isNotEmpty()).andReturn();
        String secret = field(enrol, "secret");

        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/verify", token, "{\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TOTP"));
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/verify", token,
                "{\"code\":\"" + totpNow(secret, clock.instant()) + "\"}")).andExpect(status().isNoContent());

        // the session is now a full session; an Admin cannot then remove TOTP
        mvc.perform(req(HttpMethod.DELETE, "/api/v1/auth/totp", token, null))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TOTP_REQUIRED_FOR_ADMIN"));

        // the next sign-in asks for a code
        clock.advance(Duration.ofSeconds(30));
        MvcResult second = login(admin.email(), PASSWORD, null);
        org.assertj.core.api.Assertions.assertThat(field(second, "status")).isEqualTo("TOTP_REQUIRED");
        MvcResult third = login(admin.email(), PASSWORD, totpNow(secret, clock.instant()));
        org.assertj.core.api.Assertions.assertThat(field(third, "status")).isEqualTo("SESSION");
    }

    @Test
    void aResponderCanRemoveTotp() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String token = sessionOf(u);
        String secret = field(mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/enroll", token, null)).andReturn(), "secret");
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/totp/verify", token,
                "{\"code\":\"" + totpNow(secret, clock.instant()) + "\"}")).andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(totp.isEnrolled(u.id())).isTrue();

        mvc.perform(req(HttpMethod.DELETE, "/api/v1/auth/totp", token, null)).andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(totp.isEnrolled(u.id())).isFalse();
        // password-only sign-in works again
        org.assertj.core.api.Assertions.assertThat(field(login(u.email(), PASSWORD, null), "status")).isEqualTo("SESSION");
    }

    @Test
    void passwordResetAnswers202ForEveryoneAndTheLinkWorksOnce() throws Exception {
        UserRecord admin = signUpAdmin();
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/password-reset", null, "{\"email\":\"nobody@acme.io\"}"))
                .andExpect(status().isAccepted());
        emails.reset();
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/password-reset", null, "{\"email\":\"" + admin.email() + "\"}"))
                .andExpect(status().isAccepted());
        String token = tokenIn(emails.sent.get(0).link());

        String confirm = "{\"token\":\"" + token + "\",\"newPassword\":\"a new long passphrase\"}";
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/password-reset/confirm", null, confirm)).andExpect(status().isNoContent());
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/password-reset/confirm", null, confirm)).andExpect(status().isUnauthorized());
        org.assertj.core.api.Assertions.assertThat(login(admin.email(), "a new long passphrase", null).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void acceptingAnInviteOverHttp() throws Exception {
        UserRecord admin = signUpAdmin();
        emails.reset();
        String email = uniqueEmail("http-invitee");
        users.invite(admin.orgId(), new com.firebreak.common.Actor.UserActor(admin.id()), "Invitee", email, OrgRole.VIEWER, false);
        String token = tokenIn(emails.sent.get(0).link());

        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/invite/accept", null, "{\"token\":\"" + token + "\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/invite/accept", null, "{\"token\":\"" + token + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(field(login(email, PASSWORD, null), "status")).isEqualTo("SESSION");
    }

    @Test
    void tooManyLoginAttemptsGet429() throws Exception {
        String email = uniqueEmail("flood");
        for (int i = 0; i < 10; i++) {
            mvc.perform(req(HttpMethod.POST, "/api/v1/auth/login", null, body(email, "x", null)))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(req(HttpMethod.POST, "/api/v1/auth/login", null, body(email, "x", null)))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        clock.advance(Duration.ofMinutes(2));
    }
}
