package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.OnCallProvider;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class TeamRepository {

    /** One membership row. */
    record Member(UserId user, boolean lead, boolean escalation) {}

    private static final String COLS = "id, org_id, name, archived, on_call_provider, on_call_schedule_id, created_at";

    private final JdbcClient jdbc;

    TeamRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    /** @throws org.springframework.dao.DuplicateKeyException when an active team already has that name */
    void insert(TeamRecord t) {
        jdbc.sql("insert into team (" + COLS + ", active_name_key) values (?,?,?,?,?,?,?,?)")
                .params(t.id().value(), t.orgId().value(), t.name(), t.archived(),
                        t.onCallScheduleRef() == null ? null : t.onCallScheduleRef().provider().name(),
                        t.onCallScheduleRef() == null ? null : t.onCallScheduleRef().externalScheduleId(),
                        at(t.createdAt()), t.archived() ? null : key(t.name()))
                .update();
    }

    void updateDetails(TeamId id, String name, OnCallScheduleRef ref) {
        jdbc.sql("update team set name = ?, active_name_key = ?, on_call_provider = ?, on_call_schedule_id = ? where id = ?")
                .params(name, key(name), ref == null ? null : ref.provider().name(),
                        ref == null ? null : ref.externalScheduleId(), id.value())
                .update();
    }

    void archive(TeamId id) {
        jdbc.sql("update team set archived = true, active_name_key = null where id = ?").params(id.value()).update();
    }

    Optional<TeamRecord> find(OrgId org, TeamId id) {
        return jdbc.sql("select " + COLS + " from team where org_id = ? and id = ?").params(org.value(), id.value())
                .query((rs, n) -> row(rs)).optional().map(t -> hydrate(List.of(t)).get(0));
    }

    Optional<TeamRecord> findActiveByName(OrgId org, String name) {
        return jdbc.sql("select " + COLS + " from team where org_id = ? and active_name_key = ?")
                .params(org.value(), key(name)).query((rs, n) -> row(rs)).optional().map(t -> hydrate(List.of(t)).get(0));
    }

    List<TeamRecord> list(OrgId org, boolean includeArchived) {
        String sql = "select " + COLS + " from team where org_id = ?" + (includeArchived ? "" : " and archived = false")
                + " order by created_at, id";
        return hydrate(jdbc.sql(sql).params(org.value()).query((rs, n) -> row(rs)).list());
    }

    /** Non-archived teams the user belongs to. */
    List<TeamRecord> teamsOf(OrgId org, UserId user) {
        return hydrate(jdbc.sql("select t." + COLS.replace(", ", ", t.")
                + " from team t join team_member m on m.team_id = t.id "
                + "where t.org_id = ? and t.archived = false and m.user_id = ? order by t.created_at, t.id")
                .params(org.value(), user.value()).query((rs, n) -> row(rs)).list());
    }

    void replaceMembers(TeamId team, List<Member> members) {
        jdbc.sql("delete from team_member where team_id = ?").params(team.value()).update();
        for (Member m : members) {
            jdbc.sql("insert into team_member (team_id, user_id, is_lead, is_escalation) values (?,?,?,?)")
                    .params(team.value(), m.user().value(), m.lead(), m.escalation()).update();
        }
    }

    void clearPrimaryTeamForRemoved(TeamId team, Collection<UserId> removed) {
        for (UserId u : removed) {
            jdbc.sql("update app_user set primary_team_id = null where id = ? and primary_team_id = ?")
                    .params(u.value(), team.value()).update();
        }
    }

    private static TeamRecord row(ResultSet rs) throws SQLException {
        String provider = rs.getString("on_call_provider");
        OnCallScheduleRef ref = provider == null ? null
                : new OnCallScheduleRef(OnCallProvider.valueOf(provider), rs.getString("on_call_schedule_id"));
        return new TeamRecord(new TeamId(rs.getObject("id", UUID.class)), new OrgId(rs.getObject("org_id", UUID.class)),
                rs.getString("name"), ref, rs.getBoolean("archived"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), List.of(), List.of(), List.of());
    }

    private List<TeamRecord> hydrate(List<TeamRecord> base) {
        if (base.isEmpty()) {
            return base;
        }
        List<UUID> ids = base.stream().map(t -> t.id().value()).toList();
        Map<UUID, List<UserId>> members = new LinkedHashMap<>();
        Map<UUID, List<UserId>> leads = new LinkedHashMap<>();
        Map<UUID, List<UserId>> escalation = new LinkedHashMap<>();
        jdbc.sql("select team_id, user_id, is_lead, is_escalation from team_member where team_id in (:ids) order by team_id, user_id")
                .param("ids", ids).query((rs, n) -> {
                    UUID team = rs.getObject("team_id", UUID.class);
                    UserId user = new UserId(rs.getObject("user_id", UUID.class));
                    members.computeIfAbsent(team, k -> new ArrayList<>()).add(user);
                    if (rs.getBoolean("is_lead")) {
                        leads.computeIfAbsent(team, k -> new ArrayList<>()).add(user);
                    }
                    if (rs.getBoolean("is_escalation")) {
                        escalation.computeIfAbsent(team, k -> new ArrayList<>()).add(user);
                    }
                    return 0;
                }).list();
        return base.stream().map(t -> new TeamRecord(t.id(), t.orgId(), t.name(), t.onCallScheduleRef(), t.archived(),
                t.createdAt(), members.getOrDefault(t.id().value(), List.of()), leads.getOrDefault(t.id().value(), List.of()),
                escalation.getOrDefault(t.id().value(), List.of()))).toList();
    }
}
