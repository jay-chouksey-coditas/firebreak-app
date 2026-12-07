package com.firebreak.incident.internal.persistence;

import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.Visibility;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of incident types. Every method filters by organisation. */
@Repository
public class TypeRepository {

    private static final String COLS = "id, name, description, default_severity_id, default_visibility, active";

    private final JdbcClient jdbc;

    public TypeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String fold(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    public List<IncidentTypeView> list(OrgId org, boolean includeArchived) {
        String where = includeArchived ? "" : " and active = true";
        return jdbc.sql("select " + COLS + " from incident_type where org_id = ?" + where + " order by lower(name), id")
                .params(org.value()).query((rs, n) -> view(rs)).list();
    }

    public Optional<IncidentTypeView> find(OrgId org, IncidentTypeId id) {
        return jdbc.sql("select " + COLS + " from incident_type where org_id = ? and id = ?")
                .params(org.value(), id.value()).query((rs, n) -> view(rs)).optional();
    }

    public boolean nameTaken(OrgId org, String name, IncidentTypeId except) {
        return jdbc.sql("select count(*) from incident_type where org_id = ? and name_fold = ? and id <> ?")
                .params(org.value(), fold(name), except == null ? new UUID(0, 0) : except.value())
                .query(Long.class).single() > 0;
    }

    public long countAny(OrgId org) {
        return jdbc.sql("select count(*) from incident_type where org_id = ?").params(org.value()).query(Long.class).single();
    }

    public void insert(OrgId org, IncidentTypeView v, Instant now) {
        jdbc.sql("insert into incident_type (id, org_id, name, name_fold, description, default_severity_id, default_visibility, "
                + "active, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?)")
                .params(v.id().value(), org.value(), v.name(), fold(v.name()), v.description(),
                        v.defaultSeverityId() == null ? null : v.defaultSeverityId().value(), v.defaultVisibility().name(),
                        v.active(), Sql.at(now), Sql.at(now))
                .update();
    }

    public void update(OrgId org, IncidentTypeView v, Instant now) {
        jdbc.sql("update incident_type set name = ?, name_fold = ?, description = ?, default_severity_id = ?, "
                + "default_visibility = ?, active = ?, updated_at = ? where org_id = ? and id = ?")
                .params(v.name(), fold(v.name()), v.description(),
                        v.defaultSeverityId() == null ? null : v.defaultSeverityId().value(), v.defaultVisibility().name(),
                        v.active(), Sql.at(now), org.value(), v.id().value())
                .update();
    }

    private static IncidentTypeView view(ResultSet rs) throws SQLException {
        UUID sev = Sql.uuid(rs, "default_severity_id");
        return new IncidentTypeView(new IncidentTypeId(Sql.uuid(rs, "id")), rs.getString("name"), rs.getString("description"),
                sev == null ? null : new SeverityId(sev), Visibility.valueOf(rs.getString("default_visibility")),
                rs.getBoolean("active"));
    }
}
