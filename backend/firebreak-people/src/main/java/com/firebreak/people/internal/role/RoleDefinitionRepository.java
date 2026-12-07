package com.firebreak.people.internal.role;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.internal.Sql;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of role definitions. */
@Repository
public class RoleDefinitionRepository {

    private static final String COLS = "id, org_id, role_key, name, description, built_in, sort_order, archived";

    private final JdbcClient jdbc;

    public RoleDefinitionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static RoleDefinition map(ResultSet rs, int n) throws SQLException {
        return new RoleDefinition(new RoleDefinitionId(Sql.uuid(rs, "id")), new OrgId(Sql.uuid(rs, "org_id")), rs.getString("role_key"),
                rs.getString("name"), rs.getString("description"), rs.getBoolean("built_in"), rs.getInt("sort_order"), rs.getBoolean("archived"));
    }

    public List<RoleDefinition> list(OrgId org, boolean includeArchived) {
        return jdbc.sql("select " + COLS + " from people_role_definition where org_id = ?" + (includeArchived ? "" : " and archived = false")
                + " order by sort_order, name, id").params(org.value()).query(RoleDefinitionRepository::map).list();
    }

    public Optional<RoleDefinition> byId(RoleDefinitionId id) {
        return jdbc.sql("select " + COLS + " from people_role_definition where id = ?").params(id.value())
                .query(RoleDefinitionRepository::map).optional();
    }

    public Optional<RoleDefinition> byKey(OrgId org, String key) {
        return jdbc.sql("select " + COLS + " from people_role_definition where org_id = ? and lower(role_key) = lower(?)")
                .params(org.value(), key).query(RoleDefinitionRepository::map).optional();
    }

    public int count(OrgId org) {
        return jdbc.sql("select count(*) from people_role_definition where org_id = ?").params(org.value()).query(Integer.class).single();
    }

    /** @return false when the key already exists in the organisation */
    public boolean insert(RoleDefinition r, Instant now) {
        try {
            jdbc.sql("insert into people_role_definition (id, org_id, role_key, name, description, built_in, sort_order, archived, created_at, updated_at) "
                    + "values (?,?,?,?,?,?,?,?,?,?)")
                    .params(r.id().value(), r.orgId().value(), r.key(), r.name(), r.description(), r.builtIn(), r.sortOrder(), r.archived(),
                            Sql.at(now), Sql.at(now))
                    .update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public void update(RoleDefinition r, Instant now) {
        jdbc.sql("update people_role_definition set name = ?, description = ?, sort_order = ?, archived = ?, updated_at = ? where id = ?")
                .params(r.name(), r.description(), r.sortOrder(), r.archived(), Sql.at(now), r.id().value()).update();
    }

    public int nextSortOrder(OrgId org) {
        return jdbc.sql("select coalesce(max(sort_order), 0) + 1 from people_role_definition where org_id = ?").params(org.value())
                .query(Integer.class).single();
    }
}
