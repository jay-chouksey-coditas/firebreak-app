package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    /** Where the next page starts: after this (createdAt, id). */
    record Cursor(Instant createdAt, UUID id) {}

    /** All filters optional. {@code query} is matched literally against name and email. */
    record Filter(String query, OrgRole role, UserStatus status, TeamId team) {
        Filter(String query, OrgRole role, UserStatus status) {
            this(query, role, status, null);
        }
    }

    public record SeatRow(UUID id, UserId user, OrgRole type, Instant takenAt, Instant releasedAt) {}

    private static final String COLS = "id, org_id, name, email, org_role, status, source, primary_team_id, created_at";

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static String key(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    void insert(UserRecord u) {
        jdbc.sql("insert into app_user (" + COLS + ", email_key) values (?,?,?,?,?,?,?,?,?,?)")
                .params(u.id().value(), u.orgId().value(), u.name(), u.email(), u.role().name(), u.status().name(),
                        u.source().name(), u.primaryTeamId() == null ? null : u.primaryTeamId().value(),
                        at(u.createdAt()), key(u.email()))
                .update();
        replaceContacts(u.id(), u.contactMethods());
        replaceExternalIds(u.id(), u.externalIds());
    }

    Optional<UserRecord> find(OrgId org, UserId id) {
        return jdbc.sql("select " + COLS + " from app_user where org_id = ? and id = ?")
                .params(org.value(), id.value()).query((rs, n) -> row(rs)).optional().map(this::withDetails);
    }

    /** Looks up by login email across all organisations (one org per user, B3). */
    Optional<UserRecord> findByEmail(String email) {
        return jdbc.sql("select " + COLS + " from app_user where email_key = ?").params(key(email))
                .query((rs, n) -> row(rs)).optional().map(this::withDetails);
    }

    void updateName(UserId id, String name) {
        jdbc.sql("update app_user set name = ? where id = ?").params(name, id.value()).update();
    }

    void updateRole(UserId id, OrgRole role) {
        jdbc.sql("update app_user set org_role = ? where id = ?").params(role.name(), id.value()).update();
    }

    void updateStatus(UserId id, UserStatus status) {
        jdbc.sql("update app_user set status = ? where id = ?").params(status.name(), id.value()).update();
    }

    void replaceContacts(UserId id, List<ContactMethod> methods) {
        jdbc.sql("delete from user_contact_method where user_id = ?").params(id.value()).update();
        for (int i = 0; i < methods.size(); i++) {
            ContactMethod m = methods.get(i);
            jdbc.sql("insert into user_contact_method (user_id, sort_order, type, contact_value, is_primary) values (?,?,?,?,?)")
                    .params(id.value(), i, m.type().name(), m.value(), m.primary()).update();
        }
    }

    void replaceExternalIds(UserId id, Map<ExternalIdType, String> ids) {
        jdbc.sql("delete from user_external_id where user_id = ?").params(id.value()).update();
        ids.forEach((type, value) -> jdbc.sql("insert into user_external_id (user_id, type, external_value) values (?,?,?)")
                .params(id.value(), type.name(), value).update());
    }

    long count(OrgId org, UserStatus status, OrgRole role) {
        return jdbc.sql("select count(*) from app_user where org_id = ? and status = ? and org_role = ?")
                .params(org.value(), status.name(), role.name()).query(Long.class).single();
    }

    /** Pages of users, oldest first, so users added while a reader pages never shift earlier pages. */
    List<UserRecord> page(OrgId org, Filter f, Cursor cursor, int limit) {
        StringBuilder sql = new StringBuilder("select " + COLS + " from app_user where org_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(org.value());
        if (f.query() != null && !f.query().isBlank()) {
            String like = "%" + escape(f.query().strip().toLowerCase(Locale.ROOT)) + "%";
            sql.append(" and (lower(name) like ? escape '\\' or lower(email) like ? escape '\\')");
            params.add(like);
            params.add(like);
        }
        if (f.role() != null) {
            sql.append(" and org_role = ?");
            params.add(f.role().name());
        }
        if (f.status() != null) {
            sql.append(" and status = ?");
            params.add(f.status().name());
        }
        if (f.team() != null) {
            sql.append(" and id in (select user_id from team_member where team_id = ?)");
            params.add(f.team().value());
        }
        if (cursor != null) {
            sql.append(" and (created_at > ? or (created_at = ? and id > ?))");
            params.add(at(cursor.createdAt()));
            params.add(at(cursor.createdAt()));
            params.add(cursor.id());
        }
        sql.append(" order by created_at, id limit ").append(limit);
        return hydrate(jdbc.sql(sql.toString()).params(params).query((rs, n) -> row(rs)).list());
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // --- seats ---

    void openSeat(OrgId org, UserId user, OrgRole type, Instant now) {
        jdbc.sql("insert into seat (id, org_id, user_id, type, taken_at) values (?,?,?,?,?)")
                .params(UUID.randomUUID(), org.value(), user.value(), type.name(), at(now)).update();
    }

    void closeSeat(UserId user, Instant now) {
        jdbc.sql("update seat set released_at = ? where user_id = ? and released_at is null")
                .params(at(now), user.value()).update();
    }

    List<SeatRow> seatHistory(UserId user) {
        return jdbc.sql("select id, user_id, type, taken_at, released_at from seat where user_id = ? order by taken_at, id")
                .params(user.value()).query((rs, n) -> seat(rs)).list();
    }

    List<SeatRow> openSeats(OrgId org) {
        return jdbc.sql("select id, user_id, type, taken_at, released_at from seat where org_id = ? and released_at is null order by taken_at, id")
                .params(org.value()).query((rs, n) -> seat(rs)).list();
    }

    private static SeatRow seat(ResultSet rs) throws SQLException {
        OffsetDateTime released = rs.getObject("released_at", OffsetDateTime.class);
        return new SeatRow(rs.getObject("id", UUID.class), new UserId(rs.getObject("user_id", UUID.class)),
                OrgRole.valueOf(rs.getString("type")), rs.getObject("taken_at", OffsetDateTime.class).toInstant(),
                released == null ? null : released.toInstant());
    }

    // --- mapping ---

    private UserRecord row(ResultSet rs) throws SQLException {
        UUID team = rs.getObject("primary_team_id", UUID.class);
        return new UserRecord(new UserId(rs.getObject("id", UUID.class)), new OrgId(rs.getObject("org_id", UUID.class)),
                rs.getString("name"), rs.getString("email"), OrgRole.valueOf(rs.getString("org_role")),
                UserStatus.valueOf(rs.getString("status")), UserSource.valueOf(rs.getString("source")),
                team == null ? null : new TeamId(team), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                List.of(), Map.of());
    }

    private static final int CHUNK = 500;

    record SearchResult(List<UserRecord> items, long total) {}

    /** Name or email contains the text (matched literally); anonymised users are excluded. */
    SearchResult search(OrgId org, String text, int offset, int limit) {
        String where = " from app_user where org_id = ? and status <> 'ANONYMISED'";
        List<Object> params = new ArrayList<>();
        params.add(org.value());
        if (text != null && !text.isBlank()) {
            String like = "%" + escape(text.strip().toLowerCase(Locale.ROOT)) + "%";
            where += " and (lower(name) like ? escape '\\' or lower(email) like ? escape '\\')";
            params.add(like);
            params.add(like);
        }
        long total = jdbc.sql("select count(*)" + where).params(params).query(Long.class).single();
        List<UserRecord> rows = jdbc.sql("select " + COLS + where + " order by lower(name), id limit " + limit + " offset " + offset)
                .params(params).query((rs, n) -> row(rs)).list();
        return new SearchResult(hydrate(rows), total);
    }

    /** Loads contacts, external ids and team ids for many users in a fixed number of queries per chunk. */
    List<UserRecord> hydrate(List<UserRecord> base) {
        List<UserRecord> out = new ArrayList<>(base.size());
        for (int from = 0; from < base.size(); from += CHUNK) {
            List<UserRecord> chunk = base.subList(from, Math.min(base.size(), from + CHUNK));
            List<UUID> ids = chunk.stream().map(u -> u.id().value()).toList();
            Map<UUID, List<ContactMethod>> contacts = new java.util.HashMap<>();
            jdbc.sql("select user_id, type, contact_value, is_primary from user_contact_method where user_id in (:ids) order by user_id, sort_order")
                    .param("ids", ids).query((rs, n) -> {
                        contacts.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new ArrayList<>())
                                .add(new ContactMethod(ContactMethodType.valueOf(rs.getString("type")),
                                        rs.getString("contact_value"), rs.getBoolean("is_primary")));
                        return 0;
                    }).list();
            Map<UUID, Map<ExternalIdType, String>> extIds = new java.util.HashMap<>();
            jdbc.sql("select user_id, type, external_value from user_external_id where user_id in (:ids)")
                    .param("ids", ids).query((rs, n) -> {
                        extIds.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new EnumMap<>(ExternalIdType.class))
                                .put(ExternalIdType.valueOf(rs.getString("type")), rs.getString("external_value"));
                        return 0;
                    }).list();
            Map<UUID, List<TeamId>> teams = new java.util.HashMap<>();
            jdbc.sql("select m.user_id, m.team_id from team_member m join team t on t.id = m.team_id "
                    + "where t.archived = false and m.user_id in (:ids) order by t.created_at, t.id")
                    .param("ids", ids).query((rs, n) -> {
                        teams.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new ArrayList<>())
                                .add(new TeamId(rs.getObject("team_id", UUID.class)));
                        return 0;
                    }).list();
            for (UserRecord u : chunk) {
                UUID id = u.id().value();
                out.add(new UserRecord(u.id(), u.orgId(), u.name(), u.email(), u.role(), u.status(), u.source(),
                        u.primaryTeamId(), u.createdAt(), contacts.getOrDefault(id, List.of()),
                        extIds.getOrDefault(id, Map.of()), teams.getOrDefault(id, List.of())));
            }
        }
        return out;
    }

    private UserRecord withDetails(UserRecord u) {
        return hydrate(List.of(u)).get(0);
    }

    /** The given users of one organisation; ids of other organisations are silently skipped. */
    List<UserRecord> findMany(OrgId org, java.util.Collection<UserId> ids) {
        List<UUID> all = ids.stream().map(UserId::value).distinct().toList();
        List<UserRecord> base = new ArrayList<>();
        for (int from = 0; from < all.size(); from += CHUNK) {
            base.addAll(jdbc.sql("select " + COLS + " from app_user where org_id = :org and id in (:ids)")
                    .param("org", org.value()).param("ids", all.subList(from, Math.min(all.size(), from + CHUNK)))
                    .query((rs, n) -> row(rs)).list());
        }
        return hydrate(base);
    }

    Optional<UserRecord> findByExternalId(OrgId org, ExternalIdType type, String value) {
        return jdbc.sql("select u.id, u.org_id, u.name, u.email, u.org_role, u.status, u.source, "
                + "u.primary_team_id, u.created_at from app_user u join user_external_id e on e.user_id = u.id "
                + "where u.org_id = ? and e.type = ? and e.external_value = ?")
                .params(org.value(), type.name(), value).query((rs, n) -> row(rs)).optional().map(this::withDetails);
    }

    Optional<UserRecord> findByEmailIn(OrgId org, String email) {
        return jdbc.sql("select " + COLS + " from app_user where org_id = ? and email_key = ?")
                .params(org.value(), key(email)).query((rs, n) -> row(rs)).optional().map(this::withDetails);
    }

    void updatePrimaryTeam(UserId id, TeamId team) {
        jdbc.sql("update app_user set primary_team_id = ? where id = ?")
                .params(team == null ? null : team.value(), id.value()).update();
    }
}
