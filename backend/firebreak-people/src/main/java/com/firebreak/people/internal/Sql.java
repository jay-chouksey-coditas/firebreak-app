package com.firebreak.people.internal;

import com.firebreak.common.Actor;
import com.firebreak.common.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** Small helpers for the portable SQL of this module (H2 PostgreSQL mode and PostgreSQL). */
public final class Sql {

    private Sql() {}

    public static OffsetDateTime at(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime o = rs.getObject(column, OffsetDateTime.class);
        return o == null ? null : o.toInstant();
    }

    public static UUID uuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    public static UserId user(ResultSet rs, String column) throws SQLException {
        UUID u = rs.getObject(column, UUID.class);
        return u == null ? null : new UserId(u);
    }

    public static UUID raw(UserId id) {
        return id == null ? null : id.value();
    }

    public static String encode(Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> "USER:" + u.userId().value();
            case Actor.SystemActor s -> "SYSTEM:" + s.component();
            case Actor.IntegrationActor i -> "INTEGRATION:" + i.source();
        };
    }

    public static Actor decode(String text) {
        int colon = text.indexOf(':');
        String rest = text.substring(colon + 1);
        return switch (text.substring(0, colon)) {
            case "USER" -> new Actor.UserActor(new UserId(UUID.fromString(rest)));
            case "INTEGRATION" -> new Actor.IntegrationActor(rest);
            default -> new Actor.SystemActor(rest);
        };
    }
}
