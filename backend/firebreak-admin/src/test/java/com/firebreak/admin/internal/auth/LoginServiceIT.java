package com.firebreak.admin.internal.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.internal.auth.LoginService.Status;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.admin.support.FakeAuthEmailSender;
import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LoginServiceIT extends ApiIT {

    @Autowired PasswordResetService resets;

    /** Enrols TOTP for the user the way the app does and returns the shared secret. */
    private String enrolTotp(UserRecord u) {
        String secret = totp.enrol(u.orgId(), u.id(), u.email()).secret();
        assertThat(totp.confirmEnrolment(u.orgId(), u.id(), totpNow(secret, clock.instant()))).isTrue();
        clock.advance(Duration.ofSeconds(30)); // the enrolment code is used up
        return secret;
    }

    private Actor actor(UserRecord u) {
        return new Actor.UserActor(u.id());
    }

    @Test
    void responderAndViewerWithoutTotpSignInWithPasswordOnly() {
        UserRecord admin = signUpAdmin();
        for (OrgRole role : new OrgRole[] {OrgRole.RESPONDER, OrgRole.VIEWER}) {
            UserRecord u = activeUser(admin, role);
            var r = loginService.login(u.email(), PASSWORD, null, "ip");
            assertThat(r.status()).isEqualTo(Status.SESSION);
            assertThat(sessions.authenticate(r.sessionToken())).get().extracting("user").isEqualTo(u.id());
        }
    }

    @Test
    void aResponderWithTotpMustGiveTheCode() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String secret = enrolTotp(u);

        var needsCode = loginService.login(u.email(), PASSWORD, null, "ip");
        assertThat(needsCode.status()).isEqualTo(Status.TOTP_REQUIRED);
        assertThat(needsCode.sessionToken()).isNull();

        var ok = loginService.login(u.email(), PASSWORD, totpNow(secret, clock.instant()), "ip");
        assertThat(ok.status()).isEqualTo(Status.SESSION);
        assertThat(ok.sessionToken()).isNotNull();
    }

    @Test
    void anAdminWithoutTotpGetsOnlyAnEnrolmentSession() {
        UserRecord admin = signUpAdmin();
        var r = loginService.login(admin.email(), PASSWORD, null, "ip");
        assertThat(r.status()).isEqualTo(Status.ENROLMENT_REQUIRED);
        assertThat(sessions.authenticate(r.sessionToken())).get().extracting("enrolmentOnly").isEqualTo(true);
    }

    @Test
    void anAdminWithTotpNeedsPasswordAndCode() {
        UserRecord admin = signUpAdmin();
        String secret = enrolTotp(admin);

        assertThat(loginService.login(admin.email(), PASSWORD, null, "ip").status()).isEqualTo(Status.TOTP_REQUIRED);
        assertThatThrownBy(() -> loginService.login(admin.email(), PASSWORD, "000000", "ip"))
                .isInstanceOf(UnauthorizedException.class).extracting("code").isEqualTo(LoginService.INVALID_TOTP);
        var r = loginService.login(admin.email(), PASSWORD, totpNow(secret, clock.instant()), "ip");
        assertThat(r.status()).isEqualTo(Status.SESSION);
        assertThat(sessions.authenticate(r.sessionToken())).get().extracting("enrolmentOnly").isEqualTo(false);
    }

    @Test
    void aTotpCodeWorksOnlyOnce() {
        UserRecord admin = signUpAdmin();
        String secret = enrolTotp(admin);
        String code = totpNow(secret, clock.instant());
        assertThat(loginService.login(admin.email(), PASSWORD, code, "ip").status()).isEqualTo(Status.SESSION);
        assertThatThrownBy(() -> loginService.login(admin.email(), PASSWORD, code, "ip"))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void wrongPasswordAndUnknownEmailAnswerIdentically() {
        UserRecord admin = signUpAdmin();
        Throwable wrong = catchThrowable(() -> loginService.login(admin.email(), "nope-nope-nope", null, "ip"));
        Throwable unknown = catchThrowable(() -> loginService.login("nobody@acme.io", PASSWORD, null, "ip"));
        assertThat(wrong).isInstanceOf(UnauthorizedException.class);
        assertThat(unknown).isInstanceOf(UnauthorizedException.class);
        assertThat(((UnauthorizedException) wrong).code()).isEqualTo(((UnauthorizedException) unknown).code())
                .isEqualTo(LoginService.INVALID_CREDENTIALS);
        assertThat(wrong.getMessage()).isEqualTo(unknown.getMessage());
    }

    @Test
    void deactivatedInvitedAndProvisionalUsersCannotSignIn() {
        UserRecord admin = signUpAdmin();
        UserRecord gone = activeUser(admin, OrgRole.RESPONDER);
        users.deactivate(admin.orgId(), actor(admin), gone.id());
        assertThatThrownBy(() -> loginService.login(gone.email(), PASSWORD, null, "ip")).isInstanceOf(UnauthorizedException.class);

        String pending = uniqueEmail("pending");
        users.invite(admin.orgId(), actor(admin), "Pending", pending, OrgRole.VIEWER, false);
        assertThatThrownBy(() -> loginService.login(pending, PASSWORD, null, "ip")).isInstanceOf(UnauthorizedException.class);

        // a provisional user holds no password; even if one existed they sign in only by link
        UserRecord prov = activeUser(admin, OrgRole.VIEWER);
        jdbc.sql("update app_user set source = ? where id = ?").params(UserSource.PAGED_PROVISIONAL.name(), prov.id().value()).update();
        assertThatThrownBy(() -> loginService.login(prov.email(), PASSWORD, null, "ip")).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void fiveFailuresLockTheAccountForFifteenMinutes() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        for (int i = 0; i < LoginService.MAX_FAILED_ATTEMPTS; i++) {
            assertThatThrownBy(() -> loginService.login(u.email(), "wrong-wrong-wrong", null, "ip")).isInstanceOf(UnauthorizedException.class);
        }
        // locked: even the right password is refused, with the same answer
        assertThatThrownBy(() -> loginService.login(u.email(), PASSWORD, null, "ip"))
                .isInstanceOf(UnauthorizedException.class).extracting("code").isEqualTo(LoginService.INVALID_CREDENTIALS);
        clock.advance(Duration.ofMinutes(14));
        assertThatThrownBy(() -> loginService.login(u.email(), PASSWORD, null, "ip2")).isInstanceOf(UnauthorizedException.class);
        clock.advance(Duration.ofMinutes(1));
        assertThat(loginService.login(u.email(), PASSWORD, null, "ip3").status()).isEqualTo(Status.SESSION);
    }

    @Test
    void emailIsMatchedIgnoringCaseAndSpaces() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        assertThat(loginService.login("  " + u.email().toUpperCase() + " ", PASSWORD, null, "ip").status()).isEqualTo(Status.SESSION);
    }

    @Test
    void tooManyAttemptsAreRateLimited() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> loginService.login("ghost@acme.io", "x", null, "rl-ip")).isInstanceOf(UnauthorizedException.class);
        }
        assertThatThrownBy(() -> loginService.login("ghost@acme.io", "x", null, "rl-ip")).isInstanceOf(RateLimitedException.class);
        // another client is unaffected
        assertThatThrownBy(() -> loginService.login("ghost@acme.io", "x", null, "other-ip")).isInstanceOf(UnauthorizedException.class);
        clock.advance(Duration.ofMinutes(2)); // leave the shared limiter clean for other tests
    }

    @Test
    void loginWorksWhenEverySpiIsFailing() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        emails.failWith(new IllegalStateException("email down"));
        billing.failWith(new IllegalStateException("billing down"));
        notifier.failWith(new IllegalStateException("notifier down"));
        assertThat(loginService.login(u.email(), PASSWORD, null, "ip").status()).isEqualTo(Status.SESSION);
    }

    @Test
    void passwordResetSetsANewPasswordEndsSessionsAndWorksOnce() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String session = loginService.login(u.email(), PASSWORD, null, "ip").sessionToken();
        emails.reset();

        resets.request(u.email());
        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.get(0).kind()).isEqualTo(FakeAuthEmailSender.Kind.PASSWORD_RESET);
        String token = tokenIn(emails.sent.get(0).link());

        resets.confirm(token, "a brand new passphrase");
        assertThat(sessions.authenticate(session)).isEmpty();
        assertThatThrownBy(() -> loginService.login(u.email(), PASSWORD, null, "ip")).isInstanceOf(UnauthorizedException.class);
        assertThat(loginService.login(u.email(), "a brand new passphrase", null, "ip").status()).isEqualTo(Status.SESSION);
        assertThatThrownBy(() -> resets.confirm(token, "another passphrase!!")).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void passwordResetClearsALockout() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        for (int i = 0; i < LoginService.MAX_FAILED_ATTEMPTS; i++) {
            assertThatThrownBy(() -> loginService.login(u.email(), "wrong-wrong-wrong", null, "ip")).isInstanceOf(UnauthorizedException.class);
        }
        emails.reset();
        resets.request(u.email());
        resets.confirm(tokenIn(emails.sent.get(0).link()), "fresh passphrase 123");
        assertThat(loginService.login(u.email(), "fresh passphrase 123", null, "ip2").status()).isEqualTo(Status.SESSION);
    }

    @Test
    void resetRequestsForUnknownOrInactiveUsersSendNothingAndSayNothing() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        users.deactivate(admin.orgId(), actor(admin), u.id());
        emails.reset();
        resets.request("nobody@acme.io");
        resets.request(u.email());
        resets.request(null);
        assertThat(emails.sent).isEmpty();
    }

    @Test
    void aFailingEmailSenderDoesNotChangeTheResetAnswer() {
        UserRecord admin = signUpAdmin();
        emails.failWith(new IllegalStateException("down"));
        resets.request(admin.email()); // no exception
    }

    @Test
    void resetLinksExpireAfterSixtyMinutesAndRejectGarbage() {
        UserRecord admin = signUpAdmin();
        emails.reset();
        resets.request(admin.email());
        String token = tokenIn(emails.sent.get(0).link());
        clock.advance(PasswordResetService.TOKEN_TTL);
        assertThatThrownBy(() -> resets.confirm(token, "long enough password"))
                .isInstanceOf(UnauthorizedException.class).extracting("code").isEqualTo(PasswordResetService.INVALID_TOKEN);
        assertThatThrownBy(() -> resets.confirm(Tokens.random(), "long enough password")).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> resets.confirm(null, "long enough password")).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void shortPasswordsAreRejected() {
        UserRecord admin = signUpAdmin();
        emails.reset();
        resets.request(admin.email());
        assertThatThrownBy(() -> resets.confirm(tokenIn(emails.sent.get(0).link()), "short"))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void deactivationEndsSessionsAndReactivationDoesNotBringThemBack() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String session = sessionOf(u);
        assertThat(sessions.authenticate(session)).isPresent();

        users.deactivate(admin.orgId(), actor(admin), u.id());
        assertThat(sessions.authenticate(session)).isEmpty();

        users.reactivate(admin.orgId(), actor(admin), u.id(), false);
        assertThat(users.get(admin.orgId(), u.id()).status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(sessions.authenticate(session)).isEmpty();
    }

    @Test
    void sessionsExpire() {
        UserRecord admin = signUpAdmin();
        String session = sessionOf(admin);
        clock.advance(Duration.ofHours(11));
        assertThat(sessions.authenticate(session)).isPresent();
        clock.advance(Duration.ofHours(1));
        assertThat(sessions.authenticate(session)).isEmpty();
    }

    @Test
    void acceptingAnInviteSetsThePasswordOnceAndKeepsTheSeat() {
        UserRecord admin = signUpAdmin();
        emails.reset();
        String email = uniqueEmail("invitee");
        users.invite(admin.orgId(), actor(admin), "Invitee", email, OrgRole.RESPONDER, false);
        int seatsBefore = users.seats(admin.orgId()).used();
        String token = tokenIn(emails.sent.get(0).link());

        UserRecord active = accounts.acceptInvite(token, PASSWORD);
        assertThat(active.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(seatsBefore);
        assertThat(loginService.login(email, PASSWORD, null, "ip").status()).isEqualTo(Status.SESSION);
        assertThatThrownBy(() -> accounts.acceptInvite(token, PASSWORD)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void anExpiredOrUnknownInviteTokenChangesNothing() {
        UserRecord admin = signUpAdmin();
        emails.reset();
        String email = uniqueEmail("late");
        UserRecord invited = users.invite(admin.orgId(), actor(admin), "Late", email, OrgRole.VIEWER, false);
        String token = tokenIn(emails.sent.get(0).link());
        clock.advance(Duration.ofMinutes(60));
        assertThatThrownBy(() -> accounts.acceptInvite(token, PASSWORD)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> accounts.acceptInvite(UUID.randomUUID().toString(), PASSWORD)).isInstanceOf(UnauthorizedException.class);
        assertThat(users.get(admin.orgId(), invited.id()).status()).isEqualTo(UserStatus.INVITED);
    }

    @Test
    void signUpStoresAnArgon2idHashNotThePassword() {
        UserRecord admin = signUpAdmin();
        String hash = jdbc.sql("select password_hash from local_credential where user_id = ?").params(admin.id().value())
                .query(String.class).single();
        assertThat(hash).startsWith("$argon2id$").doesNotContain(PASSWORD);
    }

    @Test
    void signUpWithATakenEmailCreatesNothing() {
        UserRecord admin = signUpAdmin();
        assertThatThrownBy(() -> accounts.signUp("Other org", "Other", admin.email(), PASSWORD))
                .isInstanceOf(ConflictException.class);
        assertThat(jdbc.sql("select count(*) from organisation where name = 'Other org'").query(Long.class).single()).isZero();
    }
}
