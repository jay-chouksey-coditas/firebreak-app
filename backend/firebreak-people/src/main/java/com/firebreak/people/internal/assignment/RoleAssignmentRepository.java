package com.firebreak.people.internal.assignment;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.RoleAssignmentId;
import com.firebreak.people.api.RoleAssignmentKind;
import com.firebreak.people.api.RoleAssignmentView;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.RoleEndReason;
import com.firebreak.people.internal.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL of role assignments. Rows are never deleted. The current holder of a role carries {@code active_key}, which is unique,
 * so even two nodes racing cannot create two active holders.
 */
@Repository
public class RoleAssignmentRepository {

    private static final String SELECT = "select a.id, a.incident_id, a.role_id, d.role_key, d.name as role_name, a.user_id, a.kind, a.assigned_at, "
            + "a.assigned_by, a.ended_at, a.ended_reason, a.handover_note, a.shift_handover_id "
            + "from people_role_assignment a join people_role_definition d on d.id = a.role_id ";

    private final JdbcClient jdbc;

    public RoleAssignmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static RoleAssignmentView map(ResultSet rs, int n) throws SQLException {
        String reason = rs.getString("ended_reason");
        return new RoleAssignmentView(new RoleAssignmentId(Sql.uuid(rs, "id")), new IncidentId(Sql.uuid(rs, "incident_id")),
                new RoleDefinitionId(Sql.uuid(rs, "role_id")), rs.getString("role_key"), rs.getString("role_name"), Sql.user(rs, "user_id"),
                RoleAssignmentKind.valueOf(rs.getString("kind")), Sql.instant(rs, "assigned_at"), Sql.decode(rs.getString("assigned_by")),
                Sql.instant(rs, "ended_at"), reason == null ? null : RoleEndReason.valueOf(reason), rs.getString("handover_note"),
                Sql.uuid(rs, "shift_handover_id"));
    }

    public List<RoleAssignmentView> history(IncidentId incident) {
        return jdbc.sql(SELECT + "where a.incident_id = ? order by a.seq").params(incident.value()).query(RoleAssignmentRepository::map).list();
    }

    public List<RoleAssignmentView> active(IncidentId incident) {
        return jdbc.sql(SELECT + "where a.incident_id = ? and a.ended_at is null order by a.seq").params(incident.value())
                .query(RoleAssignmentRepository::map).list();
    }

    public Optional<RoleAssignmentView> active(IncidentId incident, RoleDefinitionId role) {
        return jdbc.sql(SELECT + "where a.incident_id = ? and a.role_id = ? and a.ended_at is null").params(incident.value(), role.value())
                .query(RoleAssignmentRepository::map).optional();
    }

    public Optional<UserId> holderOf(IncidentId incident, String roleKey) {
        return jdbc.sql("select a.user_id from people_role_assignment a join people_role_definition d on d.id = a.role_id "
                + "where a.incident_id = ? and lower(d.role_key) = lower(?) and a.ended_at is null")
                .params(incident.value(), roleKey).query((rs, n) -> Sql.user(rs, "user_id")).optional();
    }

    public boolean everAssigned(IncidentId incident, RoleDefinitionId role) {
        return jdbc.sql("select count(*) from people_role_assignment where incident_id = ? and role_id = ?")
                .params(incident.value(), role.value()).query(Long.class).single() > 0;
    }

    public long nextSeq(IncidentId incident) {
        return jdbc.sql("select coalesce(max(seq), 0) + 1 from people_role_assignment where incident_id = ?").params(incident.value())
                .query(Long.class).single();
    }

    /** @return false when the role already has an active holder (a lost race) */
    public boolean insert(OrgId org, RoleAssignmentView r) {
        try {
            jdbc.sql("insert into people_role_assignment (id, org_id, incident_id, role_id, user_id, kind, assigned_at, assigned_by, ended_at, "
                    + "ended_reason, handover_note, shift_handover_id, active_key, seq) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(r.id().value(), org.value(), r.incidentId().value(), r.roleId().value(), r.userId().value(), r.kind().name(),
                            Sql.at(r.assignedAt()), Sql.encode(r.assignedBy()), Sql.at(r.endedAt()),
                            r.endedReason() == null ? null : r.endedReason().name(), r.handoverNote(), r.shiftHandoverId(),
                            r.endedAt() == null ? r.incidentId().value() + ":" + r.roleId().value() : null, nextSeq(r.incidentId()))
                    .update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public void end(RoleAssignmentId id, Instant at, RoleEndReason reason) {
        jdbc.sql("update people_role_assignment set ended_at = ?, ended_reason = ?, active_key = null where id = ? and ended_at is null")
                .params(Sql.at(at), reason.name(), id.value()).update();
    }

    public static UUID raw(RoleAssignmentId id) {
        return id.value();
    }
}
