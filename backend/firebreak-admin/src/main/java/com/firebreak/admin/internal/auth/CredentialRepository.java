package com.firebreak.admin.internal.auth;

import com.firebreak.common.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class CredentialRepository {

    record Credential(UserId user, String passwordHash, String totpSecret, String totpPending, Instant totpEnrolledAt,
            Long totpLastStep, int failedAttempts, Instant lockedUntil) {}

    private final JdbcClient jdbc;

    CredentialRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime at(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    Optional<Credential> find(UserId user) {
        return jdbc.sql("select user_id, password_hash, totp_secret, totp_pending, totp_enrolled_at, totp_last_step, "
                + "failed_attempts, locked_until from local_credential where user_id = ?")
                .params(user.value()).query(CredentialRepository::map).optional();
    }

    /** Sets the password, creating the credential if the user has none. Clears any lockout. */
    void savePassword(UserId user, String hash, Instant now) {
        int n = jdbc.sql("update local_credential set password_hash = ?, failed_attempts = 0, locked_until = null, updated_at = ? where user_id = ?")
                .params(hash, at(now), user.value()).update();
        if (n == 0) {
            jdbc.sql("insert into local_credential (user_id, password_hash, failed_attempts, updated_at) values (?,?,0,?)")
                    .params(user.value(), hash, at(now)).update();
        }
    }

    void recordFailure(UserId user, int attempts, Instant lockedUntil) {
        jdbc.sql("update local_credential set failed_attempts = ?, locked_until = ? where user_id = ?")
                .params(attempts, at(lockedUntil), user.value()).update();
    }

    void clearFailures(UserId user) {
        jdbc.sql("update local_credential set failed_attempts = 0, locked_until = null where user_id = ?")
                .params(user.value()).update();
    }

    boolean setPendingTotp(UserId user, String cipher, Instant now) {
        return jdbc.sql("update local_credential set totp_pending = ?, updated_at = ? where user_id = ?")
                .params(cipher, at(now), user.value()).update() == 1;
    }

    void activateTotp(UserId user, String cipher, long step, Instant now) {
        jdbc.sql("update local_credential set totp_secret = ?, totp_pending = null, totp_enrolled_at = ?, totp_last_step = ?, updated_at = ? where user_id = ?")
                .params(cipher, at(now), step, at(now), user.value()).update();
    }

    /** Moves the last used step forward; false if another request already used this step or a later one. */
    boolean advanceTotpStep(UserId user, long step) {
        return jdbc.sql("update local_credential set totp_last_step = ? where user_id = ? and (totp_last_step is null or totp_last_step < ?)")
                .params(step, user.value(), step).update() == 1;
    }

    void clearTotp(UserId user, Instant now) {
        jdbc.sql("update local_credential set totp_secret = null, totp_pending = null, totp_enrolled_at = null, totp_last_step = null, updated_at = ? where user_id = ?")
                .params(at(now), user.value()).update();
    }

    private static Credential map(ResultSet rs, int n) throws SQLException {
        OffsetDateTime enrolled = rs.getObject("totp_enrolled_at", OffsetDateTime.class);
        OffsetDateTime locked = rs.getObject("locked_until", OffsetDateTime.class);
        long step = rs.getLong("totp_last_step");
        Long lastStep = rs.wasNull() ? null : step;
        return new Credential(new UserId(rs.getObject("user_id", UUID.class)), rs.getString("password_hash"),
                rs.getString("totp_secret"), rs.getString("totp_pending"), enrolled == null ? null : enrolled.toInstant(),
                lastStep, rs.getInt("failed_attempts"), locked == null ? null : locked.toInstant());
    }
}
