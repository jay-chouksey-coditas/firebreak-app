package com.firebreak.incident.internal.persistence;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.IncidentMemberView;
import com.firebreak.incident.api.MemberSource;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of incident members. */
@Repository
public class MemberRepository {

    private final JdbcClient jdbc;

    public MemberRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String encode(Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> "USER:" + u.userId().value();
            case Actor.SystemActor s -> "SYSTEM:" + s.component();
            case Actor.IntegrationActor i -> "INTEGRATION:" + i.source();
        };
    }

    static Actor decode(String text) {
        int colon = text.indexOf(':');
        String kind = text.substring(0, colon);
        String rest = text.substring(colon + 1);
        return switch (kind) {
            case "USER" -> new Actor.UserActor(new UserId(UUID.fromString(rest)));
            case "INTEGRATION" -> new Actor.IntegrationActor(rest);
            default -> new Actor.SystemActor(rest);
        };
    }

    public List<IncidentMemberView> list(IncidentId incident) {
        return jdbc.sql("select user_id, source, reason, added_by, added_at from incident_member where incident_id = ? "
                + "order by added_at, user_id").params(incident.value()).query((rs, n) -> view(rs)).list();
    }

    public Optional<IncidentMemberView> find(IncidentId incident, UserId user) {
        return jdbc.sql("select user_id, source, reason, added_by, added_at from incident_member where incident_id = ? and user_id = ?")
                .params(incident.value(), user.value()).query((rs, n) -> view(rs)).optional();
    }

    public Optional<MemberSource> sourceOf(IncidentId incident, UserId user) {
        return jdbc.sql("select source from incident_member where incident_id = ? and user_id = ?")
                .params(incident.value(), user.value()).query((rs, n) -> MemberSource.valueOf(rs.getString(1))).optional();
    }

    public long count(IncidentId incident) {
        return jdbc.sql("select count(*) from incident_member where incident_id = ?").params(incident.value()).query(Long.class).single();
    }

    /** @return false when the user is already a member (two parallel adds of the same user leave one row) */
    public boolean insertIfAbsent(OrgId org, IncidentId incident, IncidentMemberView m) {
        return jdbc.sql("insert into incident_member (incident_id, org_id, user_id, source, reason, added_by, added_at) "
                + "values (?,?,?,?,?,?,?) on conflict do nothing")
                .params(incident.value(), org.value(), m.userId().value(), m.source().name(), m.reason(), encode(m.addedBy()),
                        Sql.at(m.addedAt()))
                .update() == 1;
    }

    public void setSource(IncidentId incident, UserId user, MemberSource source) {
        jdbc.sql("update incident_member set source = ? where incident_id = ? and user_id = ?")
                .params(source.name(), incident.value(), user.value()).update();
    }

    public boolean delete(IncidentId incident, UserId user) {
        return jdbc.sql("delete from incident_member where incident_id = ? and user_id = ?")
                .params(incident.value(), user.value()).update() == 1;
    }

    private static IncidentMemberView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        Instant at = Sql.instant(rs, "added_at");
        return new IncidentMemberView(new UserId(Sql.uuid(rs, "user_id")), MemberSource.valueOf(rs.getString("source")),
                rs.getString("reason"), decode(rs.getString("added_by")), at);
    }
}
