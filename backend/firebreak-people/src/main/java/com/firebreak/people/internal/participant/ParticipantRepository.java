package com.firebreak.people.internal.participant;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.api.ParticipantSession;
import com.firebreak.people.internal.Sql;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of participants and their sessions. */
@Repository
public class ParticipantRepository {

    public record Row(UserId userId, OrgId orgId, JoinSource joinSource, boolean seatless) {
    }

    public record OpenSession(UUID id, UserId userId, Instant joinedAt) {
    }

    private final JdbcClient jdbc;

    public ParticipantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Row row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Row(Sql.user(rs, "user_id"), new OrgId(Sql.uuid(rs, "org_id")), JoinSource.valueOf(rs.getString("join_source")),
                rs.getBoolean("seatless"));
    }

    public Optional<Row> find(IncidentId incident, UserId user) {
        return jdbc.sql("select user_id, org_id, join_source, seatless from people_participant where incident_id = ? and user_id = ?")
                .params(incident.value(), user.value()).query(ParticipantRepository::row).optional();
    }

    public List<Row> list(IncidentId incident) {
        return jdbc.sql("select p.user_id, p.org_id, p.join_source, p.seatless from people_participant p where p.incident_id = ? "
                + "order by (select min(s.joined_at) from people_participant_session s where s.incident_id = p.incident_id and s.user_id = p.user_id), p.user_id")
                .params(incident.value()).query(ParticipantRepository::row).list();
    }

    public boolean insertIfAbsent(OrgId org, IncidentId incident, UserId user, JoinSource source, boolean seatless) {
        return jdbc.sql("insert into people_participant (incident_id, user_id, org_id, join_source, seatless) values (?,?,?,?,?) on conflict do nothing")
                .params(incident.value(), user.value(), org.value(), source.name(), seatless).update() == 1;
    }

    public List<ParticipantSession> sessions(IncidentId incident, UserId user) {
        return jdbc.sql("select joined_at, left_at, join_source, leave_reason from people_participant_session where incident_id = ? and user_id = ? "
                + "order by joined_at, id").params(incident.value(), user.value()).query((rs, n) -> new ParticipantSession(
                        Sql.instant(rs, "joined_at"), Sql.instant(rs, "left_at"), JoinSource.valueOf(rs.getString("join_source")),
                        rs.getString("leave_reason") == null ? null : LeaveReason.valueOf(rs.getString("leave_reason")))).list();
    }

    public Optional<OpenSession> openSession(IncidentId incident, UserId user) {
        return jdbc.sql("select id, user_id, joined_at from people_participant_session where incident_id = ? and user_id = ? and left_at is null")
                .params(incident.value(), user.value()).query(ParticipantRepository::open).optional();
    }

    public List<OpenSession> openSessions(IncidentId incident) {
        return jdbc.sql("select id, user_id, joined_at from people_participant_session where incident_id = ? and left_at is null order by joined_at")
                .params(incident.value()).query(ParticipantRepository::open).list();
    }

    private static OpenSession open(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new OpenSession(Sql.uuid(rs, "id"), Sql.user(rs, "user_id"), Sql.instant(rs, "joined_at"));
    }

    public void openSession(IncidentId incident, UserId user, Instant at, JoinSource source) {
        jdbc.sql("insert into people_participant_session (id, incident_id, user_id, joined_at, join_source) values (?,?,?,?,?)")
                .params(UUID.randomUUID(), incident.value(), user.value(), Sql.at(at), source.name()).update();
    }

    public void closeSession(UUID id, Instant at, LeaveReason reason) {
        jdbc.sql("update people_participant_session set left_at = ?, leave_reason = ? where id = ?")
                .params(Sql.at(at), reason.name(), id).update();
    }

    /** Keys of the roles the user holds right now in the incident. */
    public List<String> currentRoleKeys(IncidentId incident, UserId user) {
        return jdbc.sql("select d.role_key from people_role_assignment a join people_role_definition d on d.id = a.role_id "
                + "where a.incident_id = ? and a.user_id = ? and a.ended_at is null order by d.sort_order, d.role_key")
                .params(incident.value(), user.value()).query(String.class).list();
    }
}
