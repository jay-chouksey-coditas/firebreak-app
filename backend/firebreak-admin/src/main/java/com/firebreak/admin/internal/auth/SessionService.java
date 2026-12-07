package com.firebreak.admin.internal.auth;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.UserDeactivated;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

/**
 * Database-backed sessions: no external dependency at login or on any request (NFR-01). A session is only valid
 * while its user is ACTIVE, so deactivation ends it at once; the {@link UserDeactivated} listener also revokes the
 * rows so they cannot come back if the user is reactivated.
 */
@Service
public class SessionService {

    /** A valid session. {@code enrolmentOnly} sessions may only enrol TOTP (an Admin without TOTP, AUTH-005). */
    public record Session(OrgId org, UserId user, OrgRole role, boolean enrolmentOnly) {}

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration ttl;

    @Autowired
    SessionService(JdbcClient jdbc, Clock clock, @Value("${firebreak.admin.auth.session-hours:12}") long hours) {
        this(jdbc, clock, Duration.ofHours(hours));
    }

    public SessionService(JdbcClient jdbc, Clock clock, Duration ttl) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.ttl = ttl;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    /** @return the raw session token */
    public String create(OrgId org, UserId user, boolean enrolmentOnly) {
        Instant now = Instant.now(clock);
        String raw = Tokens.random();
        jdbc.sql("insert into auth_session (token_hash, org_id, user_id, enrolment_only, created_at, expires_at) values (?,?,?,?,?,?)")
                .params(Tokens.hash(raw), org.value(), user.value(), enrolmentOnly, at(now), at(now.plus(ttl))).update();
        return raw;
    }

    public Optional<Session> authenticate(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("select s.org_id, s.user_id, s.enrolment_only, u.org_role from auth_session s "
                + "join app_user u on u.id = s.user_id and u.org_id = s.org_id "
                + "where s.token_hash = ? and s.revoked_at is null and s.expires_at > ? and u.status = 'ACTIVE'")
                .params(Tokens.hash(raw), at(Instant.now(clock)))
                .query((rs, n) -> new Session(new OrgId(rs.getObject("org_id", UUID.class)),
                        new UserId(rs.getObject("user_id", UUID.class)), OrgRole.valueOf(rs.getString("org_role")),
                        rs.getBoolean("enrolment_only")))
                .optional();
    }

    public void invalidate(String raw) {
        if (raw != null) {
            jdbc.sql("update auth_session set revoked_at = ? where token_hash = ? and revoked_at is null")
                    .params(at(Instant.now(clock)), Tokens.hash(raw)).update();
        }
    }

    public void invalidateAll(UserId user) {
        jdbc.sql("update auth_session set revoked_at = ? where user_id = ? and revoked_at is null")
                .params(at(Instant.now(clock)), user.value()).update();
    }

    /** After TOTP enrolment the user's restricted sessions become full sessions. */
    public void liftEnrolmentOnly(UserId user) {
        jdbc.sql("update auth_session set enrolment_only = false where user_id = ?").params(user.value()).update();
    }

    @ApplicationModuleListener
    void on(UserDeactivated event) {
        invalidateAll(event.userId());
    }
}
