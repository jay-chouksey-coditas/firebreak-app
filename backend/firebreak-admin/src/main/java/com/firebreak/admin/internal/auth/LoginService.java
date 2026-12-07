package com.firebreak.admin.internal.auth;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.UnauthorizedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Firebreak's own login: email and password, then a TOTP code when enrolled (B1). Everything here is local: no
 * email, billing or integration call is made, so login works when those are down (NFR-01, NFR-02).
 * <p>
 * Every failure to identify the person answers the same way, so the response never says whether an email exists,
 * whether the password was right for a deactivated user, or whether the account is locked.
 */
@Service
public class LoginService {

    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String INVALID_TOTP = "INVALID_TOTP";
    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final Duration LOCKOUT = Duration.ofMinutes(15);

    public enum Status { SESSION, TOTP_REQUIRED, ENROLMENT_REQUIRED }

    /** {@code sessionToken} is null for TOTP_REQUIRED. */
    public record LoginResult(Status status, String sessionToken) {}

    private final UserService users;
    private final CredentialRepository credentials;
    private final PasswordHasher hasher;
    private final TotpService totp;
    private final SessionService sessions;
    private final LoginRateLimiter limiter;
    private final Clock clock;

    public LoginService(UserService users, CredentialRepository credentials, PasswordHasher hasher, TotpService totp,
            SessionService sessions, LoginRateLimiter limiter, Clock clock) {
        this.users = users;
        this.credentials = credentials;
        this.hasher = hasher;
        this.totp = totp;
        this.sessions = sessions;
        this.limiter = limiter;
        this.clock = clock;
    }

    /**
     * @param totpCode the code, or null when the caller has none yet
     * @param clientKey who is asking (the client address); with the email it forms the rate-limit key
     */
    public LoginResult login(String email, String password, String totpCode, String clientKey) {
        String mail = email == null ? "" : email.strip().toLowerCase(java.util.Locale.ROOT);
        if (!limiter.tryAcquire(clientKey + "|" + mail)) {
            throw new RateLimitedException("Too many login attempts. Try again later.");
        }
        String pw = password == null ? "" : password;
        Optional<UserRecord> found = users.findByEmail(mail);
        Optional<CredentialRepository.Credential> cred = found.flatMap(u -> credentials.find(u.id()));
        if (found.isEmpty() || cred.isEmpty()) {
            hasher.burn(pw);
            throw invalid();
        }
        UserRecord user = found.get();
        CredentialRepository.Credential c = cred.get();
        Instant now = Instant.now(clock);
        if (c.lockedUntil() != null && c.lockedUntil().isAfter(now)) {
            hasher.burn(pw);
            throw invalid();
        }
        if (!hasher.matches(pw, c.passwordHash())) {
            fail(user, c, now);
            throw invalid();
        }
        // Provisional users sign in only by one-time link, and only ACTIVE users sign in at all (AUTH-018..021).
        if (user.status() != UserStatus.ACTIVE || user.source() == UserSource.PAGED_PROVISIONAL) {
            throw invalid();
        }
        boolean enrolled = c.totpSecret() != null;
        if (enrolled) {
            if (totpCode == null || totpCode.isBlank()) {
                return new LoginResult(Status.TOTP_REQUIRED, null);
            }
            if (!totp.verify(user.orgId(), user.id(), totpCode)) {
                fail(user, c, now);
                throw UnauthorizedException.withCode(INVALID_TOTP, "The code is not valid");
            }
        }
        credentials.clearFailures(user.id());
        if (!enrolled && user.role() == OrgRole.ADMIN) {
            // An Admin cannot finish signing in without TOTP: the session may only enrol it (AC21).
            return new LoginResult(Status.ENROLMENT_REQUIRED, sessions.create(user.orgId(), user.id(), true));
        }
        return new LoginResult(Status.SESSION, sessions.create(user.orgId(), user.id(), false));
    }

    private void fail(UserRecord user, CredentialRepository.Credential c, Instant now) {
        int attempts = c.failedAttempts() + 1;
        if (attempts >= MAX_FAILED_ATTEMPTS) {
            credentials.recordFailure(user.id(), 0, now.plus(LOCKOUT));
        } else {
            credentials.recordFailure(user.id(), attempts, c.lockedUntil());
        }
    }

    private static UnauthorizedException invalid() {
        return UnauthorizedException.withCode(INVALID_CREDENTIALS, "Email or password is not correct");
    }
}
