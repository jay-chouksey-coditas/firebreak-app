package com.firebreak.admin.internal.auth;

import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.spi.AuthEmailSender;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.UnauthorizedException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** Password reset by an emailed single-use link (60 minutes, G-31). The request never reveals whether an email exists. */
@Service
public class PasswordResetService {

    public static final String INVALID_TOKEN = "INVALID_TOKEN";
    public static final Duration TOKEN_TTL = Duration.ofMinutes(60);

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final UserService users;
    private final CredentialRepository credentials;
    private final AuthTokens tokens;
    private final PasswordHasher hasher;
    private final SessionService sessions;
    private final AuthEmailSender emails;
    private final TransactionOperations tx;
    private final Clock clock;
    private final String baseUrl;

    PasswordResetService(UserService users, CredentialRepository credentials, AuthTokens tokens, PasswordHasher hasher,
            SessionService sessions, AuthEmailSender emails, TransactionOperations tx, Clock clock,
            @Value("${firebreak.base-url:http://localhost:5173}") String baseUrl) {
        this.users = users;
        this.credentials = credentials;
        this.tokens = tokens;
        this.hasher = hasher;
        this.sessions = sessions;
        this.emails = emails;
        this.tx = tx;
        this.clock = clock;
        this.baseUrl = baseUrl;
    }

    /** Sends a reset link if an ACTIVE user with a local password has this email. Always returns normally. */
    public void request(String email) {
        UserRecord user = users.findByEmail(email).orElse(null);
        if (user == null || user.status() != UserStatus.ACTIVE || credentials.find(user.id()).isEmpty()) {
            return;
        }
        String raw = tokens.issue(user.orgId(), user.id(), AuthTokens.Purpose.PASSWORD_RESET, TOKEN_TTL);
        try {
            emails.sendPasswordReset(user.orgId(), user.id(), user.email(),
                    URI.create(baseUrl + "/login/reset?token=" + raw));
        } catch (RuntimeException e) {
            log.warn("Password reset email for user {} failed", user.id().value(), e); // never shown to the caller
        }
    }

    /** Sets the new password, clears any lockout and ends every session of the user. */
    public void confirm(String token, String newPassword) {
        PasswordPolicy.validate(newPassword);
        String hash = hasher.hash(newPassword);
        tx.executeWithoutResult(status -> {
            AuthTokens.Consumed c = tokens.consume(token, AuthTokens.Purpose.PASSWORD_RESET)
                    .orElseThrow(() -> UnauthorizedException.withCode(INVALID_TOKEN, "This link is not valid or has expired"));
            UserRecord user = users.find(c.org(), c.user()).orElse(null);
            if (user == null || user.status() != UserStatus.ACTIVE) {
                throw UnauthorizedException.withCode(INVALID_TOKEN, "This link is not valid or has expired");
            }
            credentials.savePassword(user.id(), hash, Instant.now(clock));
            sessions.invalidateAll(user.id());
        });
    }
}
