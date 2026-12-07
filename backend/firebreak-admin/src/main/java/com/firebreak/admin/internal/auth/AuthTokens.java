package com.firebreak.admin.internal.auth;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Single-use links for invites and password resets. Only the SHA-256 of a token is stored. A token is invalid at
 * exactly its expiry time (G-33), and issuing a new one for the same user and purpose retires the earlier ones.
 */
@Component
public class AuthTokens {

    public enum Purpose { INVITE, PASSWORD_RESET }

    public record Consumed(OrgId org, UserId user) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    AuthTokens(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    /** @return the raw token, to be put in a link and not kept anywhere else */
    public String issue(OrgId org, UserId user, Purpose purpose, Duration ttl) {
        Instant now = Instant.now(clock);
        jdbc.sql("update auth_token set used_at = ? where user_id = ? and purpose = ? and used_at is null")
                .params(at(now), user.value(), purpose.name()).update();
        String raw = Tokens.random();
        jdbc.sql("insert into auth_token (token_hash, org_id, user_id, purpose, created_at, expires_at) values (?,?,?,?,?,?)")
                .params(Tokens.hash(raw), org.value(), user.value(), purpose.name(), at(now), at(now.plus(ttl))).update();
        return raw;
    }

    /** Uses the token. Empty if it is unknown, of another purpose, expired or already used; one caller wins a race. */
    public Optional<Consumed> consume(String raw, Purpose purpose) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String hash = Tokens.hash(raw);
        Instant now = Instant.now(clock);
        int updated = jdbc.sql("update auth_token set used_at = ? where token_hash = ? and purpose = ? and used_at is null and expires_at > ?")
                .params(at(now), hash, purpose.name(), at(now)).update();
        if (updated != 1) {
            return Optional.empty();
        }
        return jdbc.sql("select org_id, user_id from auth_token where token_hash = ?").params(hash)
                .query((rs, n) -> new Consumed(new OrgId(rs.getObject("org_id", UUID.class)),
                        new UserId(rs.getObject("user_id", UUID.class)))).optional();
    }
}
