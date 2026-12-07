package com.firebreak.admin.internal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.GrantResult;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.PagedParticipation;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class OneTimeLoginLinkIT extends ApiIT {

    @Autowired PagedParticipation paged;
    @Autowired OneTimeLoginLinkService links;
    @Autowired AccessPolicy access;

    private record Provisional(UserRecord admin, UserRecord user, IncidentId incident, String token) {}

    private Provisional provisional() {
        UserRecord admin = signUpAdmin();
        IncidentId x = new IncidentId(UUID.randomUUID());
        emails.reset();
        UserId id = paged.provisionPagedUser(admin.orgId(), uniqueEmail("prov"), "Prov Person", x);
        return new Provisional(admin, users.get(admin.orgId(), id), x, lastToken());
    }

    private String lastToken() {
        String link = emails.sent.get(emails.sent.size() - 1).link().toString();
        assertThat(link).startsWith("https://app.test/api/v1/auth/login-link/");
        return link.substring(link.lastIndexOf('/') + 1);
    }

    @Test
    void theLinkStartsASessionAndNamesTheIncident() throws Exception { // AUTH-011, 040
        Provisional p = provisional();
        var body = json(call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isOk()));
        assertThat(body.path("redirectTo").asString()).isEqualTo("/incidents/" + p.incident().value());
        String session = body.path("sessionToken").asString();
        call(HttpMethod.GET, "/api/v1/me", session, null).andExpect(status().isOk()).andExpect(jsonPath("$.orgRole").value("VIEWER"));
        assertThat(jdbc.sql("select used_at from one_time_login_link where user_id = ?").params(p.user().id().value())
                .query(java.time.OffsetDateTime.class).optional()).isPresent();

        paged.grantPagedParticipation(p.admin().orgId(), p.user().id(), p.incident(), clock.instant());
        Actor who = new Actor.UserActor(p.user().id());
        assertThat(access.canActInIncident(p.admin().orgId(), who, p.incident())).isTrue();
        assertThat(access.canActInIncident(p.admin().orgId(), who, new IncidentId(UUID.randomUUID()))).isFalse();
        call(HttpMethod.GET, "/api/v1/audit-events", session, null).andExpect(status().isForbidden()); // admin pages stay closed
    }

    @Test
    void aLinkRequestedWithoutAnIncidentGoesToTheHomePage() throws Exception { // AUTH-010, 012
        Provisional p = provisional();
        emails.reset();
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":\"" + p.user().email() + "\"}").andExpect(status().isAccepted());
        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.get(0).incident()).isNull();
        assertThat(emails.sent.get(0).user()).isEqualTo(p.user().id());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + lastToken(), null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.redirectTo").value("/"));
    }

    @Test
    void onlyTheEmailOfAProvisionalUserGetsALinkButTheAnswerIsAlwaysTheSame() throws Exception { // AUTH-022, 023
        UserRecord admin = signUpAdmin();
        UserRecord responder = activeUser(admin, OrgRole.RESPONDER);
        emails.reset();
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":\"" + responder.email() + "\"}").andExpect(status().isAccepted());
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":\"" + uniqueEmail("nobody") + "\"}").andExpect(status().isAccepted());
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":null}").andExpect(status().isAccepted());
        assertThat(emails.sent).isEmpty();
    }

    @Test
    void aUsedLinkIsRejected() throws Exception { // AUTH-024
        Provisional p = provisional();
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isOk());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_LINK"));
    }

    @Test
    void aLinkWorksUntilTheInstantItExpires() throws Exception { // AUTH-025, 030, 031
        Provisional inside = provisional();
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + inside.token(), null, null).andExpect(status().isOk());

        Provisional exact = provisional();
        clock.advance(Duration.ofMinutes(15));
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + exact.token(), null, null).andExpect(status().isUnauthorized());

        Provisional late = provisional();
        clock.advance(Duration.ofMinutes(15).plusSeconds(1));
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + late.token(), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void tamperedAndRandomTokensAreRejected() throws Exception { // AUTH-026
        Provisional p = provisional();
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token().substring(0, p.token().length() - 1) + "x", null, null)
                .andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + UUID.randomUUID(), null, null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/v1/auth/login-link/%20", null, null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isOk()); // the real one still works
    }

    @Test
    void aNewLinkRetiresTheEarlierOne() throws Exception { // AUTH-035 (G-35: the plan says a new link replaces older ones)
        Provisional p = provisional();
        String first = p.token();
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":\"" + p.user().email() + "\"}").andExpect(status().isAccepted());
        String second = lastToken();
        assertThat(second).isNotEqualTo(first);
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + first, null, null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + second, null, null).andExpect(status().isOk());
    }

    @Test
    void aProvisionalUserHasNoPasswordLogin() throws Exception { // AUTH-021
        Provisional p = provisional();
        call(HttpMethod.POST, "/api/v1/auth/login", null,
                "{\"email\":\"" + p.user().email() + "\",\"password\":\"" + PASSWORD + "\"}").andExpect(status().isUnauthorized());
    }

    @Test
    void aPersonConvertedToAPaidRoleNoLongerGetsOrUsesLinks() throws Exception { // AUTH-038
        Provisional p = provisional();
        users.changeRole(p.admin().orgId(), new Actor.UserActor(p.admin().id()), p.user().id(), OrgRole.RESPONDER, false);
        emails.reset();
        call(HttpMethod.POST, "/api/v1/auth/login-link", null, "{\"email\":\"" + p.user().email() + "\"}").andExpect(status().isAccepted());
        assertThat(emails.sent).isEmpty();
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void onlyTheHashOfATokenIsStored() { // AUTH-039
        Provisional p = provisional();
        assertThat(jdbc.sql("select count(*) from one_time_login_link where token_hash = ?").params(p.token()).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from one_time_login_link where token_hash = ?").params(Tokens.hash(p.token()))
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select expires_at - created_at from one_time_login_link where user_id = ?").params(p.user().id().value())
                .query((rs, n) -> rs.getObject(1)).single()).isNotNull();
    }

    @Test
    void aDeactivatedPersonCannotUseTheirLink() throws Exception {
        Provisional p = provisional();
        users.deactivate(p.admin().orgId(), new Actor.UserActor(p.admin().id()), p.user().id());
        call(HttpMethod.GET, "/api/v1/auth/login-link/" + p.token(), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void twoParallelUsesOfOneLinkStartExactlyOneSession() throws Exception { // AUTH-034
        Provisional p = provisional();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> fs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    try {
                        links.signIn(p.token());
                        return true;
                    } catch (UnauthorizedException e) {
                        return false;
                    }
                }));
            }
            go.countDown();
            int wins = 0;
            for (var f : fs) {
                wins += f.get() ? 1 : 0;
            }
            assertThat(wins).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void servicePathsMatchTheHttpOnes() {
        Provisional p = provisional();
        assertThat(links.signIn(p.token()).incident()).contains(p.incident());
        String again = links.issue(p.admin().orgId(), p.user().id(), Optional.empty());
        assertThat(links.signIn(again).incident()).isEmpty();
        assertThatThrownBy(() -> links.signIn(again)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> links.signIn(null)).isInstanceOf(UnauthorizedException.class);
        assertThat(paged.grantPagedParticipation(p.admin().orgId(), p.user().id(), p.incident(), clock.instant())).isEqualTo(GrantResult.GRANTED);
    }
}
