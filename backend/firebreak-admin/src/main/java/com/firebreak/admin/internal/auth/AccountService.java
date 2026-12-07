package com.firebreak.admin.internal.auth;

import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.UnauthorizedException;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/** The steps that create or activate an account and set its first password: sign-up and accepting an invite. */
@Service
public class AccountService {

    private final UserService users;
    private final CredentialRepository credentials;
    private final AuthTokens tokens;
    private final PasswordHasher hasher;
    private final TransactionOperations tx;
    private final Clock clock;

    AccountService(UserService users, CredentialRepository credentials, AuthTokens tokens, PasswordHasher hasher,
            TransactionOperations tx, Clock clock) {
        this.users = users;
        this.credentials = credentials;
        this.tokens = tokens;
        this.hasher = hasher;
        this.tx = tx;
        this.clock = clock;
    }

    /** Creates a FREE organisation, its first Admin and the Admin's password in one transaction (AC1). */
    public UserRecord signUp(String orgName, String userName, String email, String password) {
        PasswordPolicy.validate(password);
        String hash = hasher.hash(password);
        return tx.execute(status -> {
            UserRecord admin = users.signUp(orgName, userName, email);
            credentials.savePassword(admin.id(), hash, Instant.now(clock));
            return admin;
        });
    }

    /** Uses the invite link: the user becomes ACTIVE and gets the password they chose. The seat is unchanged. */
    public UserRecord acceptInvite(String token, String password) {
        PasswordPolicy.validate(password);
        String hash = hasher.hash(password);
        return tx.execute(status -> {
            AuthTokens.Consumed c = tokens.consume(token, AuthTokens.Purpose.INVITE).orElseThrow(
                    () -> UnauthorizedException.withCode(PasswordResetService.INVALID_TOKEN, "This link is not valid or has expired"));
            UserRecord active = users.acceptInvite(c.org(), c.user());
            credentials.savePassword(active.id(), hash, Instant.now(clock));
            return active;
        });
    }
}
