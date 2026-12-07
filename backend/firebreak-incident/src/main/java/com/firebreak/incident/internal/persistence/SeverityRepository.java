package com.firebreak.incident.internal.persistence;

import com.firebreak.common.OrgId;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** SQL of severity definitions. Every method filters by organisation. */
@Repository
public class SeverityRepository {

    private static final String COLS = "id, sev_key, name, rank_no, definition, examples_json, pir_required, active";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public SeverityRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<SeverityView> list(OrgId org, boolean includeArchived) {
        String where = includeArchived ? "" : " and active = true";
        return jdbc.sql("select " + COLS + " from incident_severity where org_id = ?" + where + " order by rank_no")
                .params(org.value()).query((rs, n) -> view(rs)).list();
    }

    public Optional<SeverityView> find(OrgId org, SeverityId id) {
        return jdbc.sql("select " + COLS + " from incident_severity where org_id = ? and id = ?")
                .params(org.value(), id.value()).query((rs, n) -> view(rs)).optional();
    }

    public boolean keyExists(OrgId org, String key) {
        return jdbc.sql("select count(*) from incident_severity where org_id = ? and sev_key = ?")
                .params(org.value(), key).query(Long.class).single() > 0;
    }

    public boolean rankUsed(OrgId org, int rank) {
        return jdbc.sql("select count(*) from incident_severity where org_id = ? and rank_no = ?")
                .params(org.value(), rank).query(Long.class).single() > 0;
    }

    public int nextRank(OrgId org) {
        return jdbc.sql("select coalesce(max(rank_no), 0) + 1 from incident_severity where org_id = ?")
                .params(org.value()).query(Integer.class).single();
    }

    public long countAny(OrgId org) {
        return jdbc.sql("select count(*) from incident_severity where org_id = ?").params(org.value()).query(Long.class).single();
    }

    /** Locks the severity rows of the organisation until the transaction ends, so two archives cannot both pass the last-active check. */
    public void lockAll(OrgId org) {
        jdbc.sql("select id from incident_severity where org_id = ? for update").params(org.value()).query((rs, n) -> 1).list();
    }

    public long countActive(OrgId org) {
        return jdbc.sql("select count(*) from incident_severity where org_id = ? and active = true")
                .params(org.value()).query(Long.class).single();
    }

    public void insert(OrgId org, SeverityView v, Instant now) {
        jdbc.sql("insert into incident_severity (id, org_id, sev_key, name, rank_no, definition, examples_json, pir_required, "
                + "active, created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?)")
                .params(v.id().value(), org.value(), v.key(), v.name(), v.rank(), v.definition(),
                        json.writeValueAsString(v.examples()), v.pirRequired(), v.active(), Sql.at(now), Sql.at(now))
                .update();
    }

    public void update(OrgId org, SeverityView v, Instant now) {
        jdbc.sql("update incident_severity set name = ?, definition = ?, examples_json = ?, pir_required = ?, active = ?, "
                + "updated_at = ? where org_id = ? and id = ?")
                .params(v.name(), v.definition(), json.writeValueAsString(v.examples()), v.pirRequired(), v.active(),
                        Sql.at(now), org.value(), v.id().value())
                .update();
    }

    /** Moves every rank out of the way (negative) so a reorder can assign the new ranks without tripping the unique constraint. */
    public void negateRanks(OrgId org) {
        jdbc.sql("update incident_severity set rank_no = -rank_no where org_id = ?").params(org.value()).update();
    }

    public void setRank(OrgId org, SeverityId id, int rank, Instant now) {
        jdbc.sql("update incident_severity set rank_no = ?, updated_at = ? where org_id = ? and id = ?")
                .params(rank, Sql.at(now), org.value(), id.value()).update();
    }

    private SeverityView view(ResultSet rs) throws SQLException {
        List<String> examples = json.readValue(rs.getString("examples_json"), new TypeReference<List<String>>() { });
        return new SeverityView(new SeverityId(Sql.uuid(rs, "id")), rs.getString("sev_key"), rs.getString("name"),
                rs.getInt("rank_no"), rs.getString("definition"), examples, rs.getBoolean("pir_required"), rs.getBoolean("active"));
    }
}
