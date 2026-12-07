package com.firebreak.catalog.internal.persistence;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.RunbookLinkId;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.Tier;
import com.firebreak.catalog.internal.domain.ServiceRules;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * All SQL of the catalog. Every method takes the organisation and filters by it; an id from another organisation is
 * simply not found. Writes of the core row are guarded by {@code version} (optimistic locking, I8).
 */
@Repository
public class ServiceRepository {

    private static final String COLS = "id, org_id, service_key, name, owning_team_id, tier, oncall_tool, "
            + "oncall_external_id, oncall_policy_id, status, owner_missing, version, created_at, updated_at";

    /** Children of a set of services, keyed by service id. */
    public record Children(
            Map<ServiceId, Set<ServiceId>> dependencies,
            Map<ServiceId, List<RunbookLink>> runbooks,
            Map<ServiceId, List<AlertMatchRule>> rules) {
    }

    /** One edge: {@code from} depends on {@code to}. */
    public record Edge(ServiceId from, ServiceId to) {
    }

    public record Page(List<ServiceRow> rows, long total) {
    }

    private final JdbcClient jdbc;

    public ServiceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime at(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    // ------------------------------------------------------------------ core row

    /** @throws org.springframework.dao.DuplicateKeyException when the key, or the name of an active service, is taken */
    public void insert(ServiceRow r) {
        jdbc.sql("insert into catalog_service (" + COLS + ", active_name_fold) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(r.id().value(), r.orgId().value(), r.key(), r.name(), r.owningTeamId().value(),
                        r.tier() == null ? null : r.tier().name(),
                        r.onCallRef() == null ? null : r.onCallRef().tool().name(),
                        r.onCallRef() == null ? null : r.onCallRef().externalServiceId(),
                        r.onCallRef() == null ? null : r.onCallRef().escalationPolicyId(),
                        r.status().name(), r.ownerMissing(), r.version(), at(r.createdAt()), at(r.updatedAt()),
                        r.active() ? ServiceRules.nameFold(r.name()) : null)
                .update();
    }

    /**
     * Writes the core columns, but only if the stored version equals {@code expectedVersion}; the row's own
     * {@code version} is the new one.
     *
     * @return false when another write got there first
     */
    public boolean update(ServiceRow r, long expectedVersion) {
        return jdbc.sql("update catalog_service set name = ?, active_name_fold = ?, owning_team_id = ?, tier = ?, "
                + "oncall_tool = ?, oncall_external_id = ?, oncall_policy_id = ?, status = ?, owner_missing = ?, "
                + "version = ?, updated_at = ? where org_id = ? and id = ? and version = ?")
                .params(r.name(), r.active() ? ServiceRules.nameFold(r.name()) : null, r.owningTeamId().value(),
                        r.tier() == null ? null : r.tier().name(),
                        r.onCallRef() == null ? null : r.onCallRef().tool().name(),
                        r.onCallRef() == null ? null : r.onCallRef().externalServiceId(),
                        r.onCallRef() == null ? null : r.onCallRef().escalationPolicyId(),
                        r.status().name(), r.ownerMissing(), r.version(), at(r.updatedAt()),
                        r.orgId().value(), r.id().value(), expectedVersion)
                .update() == 1;
    }

    /** Frees the active-name slot of these services so a batch of renames cannot trip the unique constraint midway. */
    public void clearActiveNames(OrgId org, Collection<ServiceId> ids) {
        for (ServiceId id : ids) {
            jdbc.sql("update catalog_service set active_name_fold = null where org_id = ? and id = ?")
                    .params(org.value(), id.value()).update();
        }
    }

    public Optional<ServiceRow> find(OrgId org, ServiceId id) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? and id = ?")
                .params(org.value(), id.value()).query((rs, n) -> row(rs)).optional();
    }

    public Optional<ServiceRow> findByKey(OrgId org, String key) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? and service_key = ?")
                .params(org.value(), key).query((rs, n) -> row(rs)).optional();
    }

    /** Keeps archived services; drops unknown and other-organisation ids. Ordered by name, then id. */
    public List<ServiceRow> findAll(OrgId org, Collection<ServiceId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<UUID> raw = ids.stream().map(ServiceId::value).distinct().toList();
        List<ServiceRow> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i += 500) {
            out.addAll(jdbc.sql("select " + COLS + " from catalog_service where org_id = :org and id in (:ids) "
                    + "order by lower(name), id")
                    .param("org", org.value()).param("ids", raw.subList(i, Math.min(raw.size(), i + 500)))
                    .query((rs, n) -> row(rs)).list());
        }
        return out;
    }

    /** Every service of the organisation, archived ones included. */
    public List<ServiceRow> findEveryone(OrgId org) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? order by service_key")
                .params(org.value()).query((rs, n) -> row(rs)).list();
    }

    public List<ServiceRow> findActive(OrgId org) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? and status = 'ACTIVE' order by service_key")
                .params(org.value()).query((rs, n) -> row(rs)).list();
    }

    public List<ServiceRow> findByOwningTeam(OrgId org, TeamId team) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? and owning_team_id = ? "
                + "order by lower(name), id").params(org.value(), team.value()).query((rs, n) -> row(rs)).list();
    }

    /** Services of a team whose {@code ownerMissing} flag is still false. */
    public List<ServiceRow> findNotYetFlagged(OrgId org, TeamId team) {
        return jdbc.sql("select " + COLS + " from catalog_service where org_id = ? and owning_team_id = ? "
                + "and owner_missing = false order by service_key").params(org.value(), team.value())
                .query((rs, n) -> row(rs)).list();
    }

    /** Sets the flag and bumps the version of every not-yet-flagged service of the team in one statement. */
    public int flagOwnerMissing(OrgId org, TeamId team, Instant now) {
        return jdbc.sql("update catalog_service set owner_missing = true, version = version + 1, updated_at = ? "
                + "where org_id = ? and owning_team_id = ? and owner_missing = false")
                .params(at(now), org.value(), team.value()).update();
    }

    public boolean activeNameTaken(OrgId org, String nameFold, ServiceId exclude) {
        return jdbc.sql("select count(*) from catalog_service where org_id = ? and active_name_fold = ? and id <> ?")
                .params(org.value(), nameFold, exclude == null ? new UUID(0, 0) : exclude.value())
                .query(Long.class).single() > 0;
    }

    public boolean keyTaken(OrgId org, String key) {
        return jdbc.sql("select count(*) from catalog_service where org_id = ? and service_key = ?")
                .params(org.value(), key).query(Long.class).single() > 0;
    }

    /** ACTIVE-by-default search; sorted by lower-cased name then id. The text is matched literally. */
    public Page search(OrgId org, ServiceQuery q) {
        StringBuilder where = new StringBuilder(" where org_id = :org and status = :status");
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("org", org.value());
        p.put("status", (q.status() == null ? ServiceStatus.ACTIVE : q.status()).name());
        if (q.teamId() != null) {
            where.append(" and owning_team_id = :team");
            p.put("team", q.teamId().value());
        }
        if (q.tier() != null) {
            where.append(" and tier = :tier");
            p.put("tier", q.tier().name());
        }
        if (q.text() != null && !q.text().isBlank()) {
            String like = "%" + escapeLike(q.text().strip().toLowerCase(Locale.ROOT)) + "%";
            where.append(" and (lower(name) like :q escape '\\' or service_key like :q escape '\\')");
            p.put("q", like);
        }
        long total = jdbc.sql("select count(*) from catalog_service" + where).params(p).query(Long.class).single();
        Map<String, Object> pp = new LinkedHashMap<>(p);
        pp.put("limit", q.size());
        pp.put("offset", (long) q.page() * q.size());
        List<ServiceRow> rows = jdbc.sql("select " + COLS + " from catalog_service" + where
                + " order by lower(name), id limit :limit offset :offset").params(pp).query((rs, n) -> row(rs)).list();
        return new Page(rows, total);
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ------------------------------------------------------------------ children

    public Children children(OrgId org, Collection<ServiceId> ids) {
        Map<ServiceId, Set<ServiceId>> deps = new LinkedHashMap<>();
        Map<ServiceId, List<RunbookLink>> runbooks = new LinkedHashMap<>();
        Map<ServiceId, List<AlertMatchRule>> rules = new LinkedHashMap<>();
        List<UUID> raw = ids.stream().map(ServiceId::value).distinct().toList();
        for (int i = 0; i < raw.size(); i += 500) {
            List<UUID> chunk = raw.subList(i, Math.min(raw.size(), i + 500));
            jdbc.sql("select service_id, depends_on_id from catalog_dependency where org_id = :org and service_id in (:ids) "
                    + "order by service_id, depends_on_id").param("org", org.value()).param("ids", chunk)
                    .query((rs, n) -> {
                        deps.computeIfAbsent(new ServiceId(rs.getObject(1, UUID.class)), k -> new LinkedHashSet<>())
                                .add(new ServiceId(rs.getObject(2, UUID.class)));
                        return 0;
                    }).list();
            jdbc.sql("select id, service_id, sort_order, title, url from catalog_runbook "
                    + "where org_id = :org and service_id in (:ids) order by service_id, sort_order")
                    .param("org", org.value()).param("ids", chunk)
                    .query((rs, n) -> {
                        runbooks.computeIfAbsent(new ServiceId(rs.getObject(2, UUID.class)), k -> new ArrayList<>())
                                .add(new RunbookLink(new RunbookLinkId(rs.getObject(1, UUID.class)), rs.getString(4),
                                        rs.getString(5), rs.getInt(3), List.of()));
                        return 0;
                    }).list();
            jdbc.sql("select service_id, label_key, label_value from catalog_alert_rule "
                    + "where org_id = :org and service_id in (:ids) order by service_id, sort_order")
                    .param("org", org.value()).param("ids", chunk)
                    .query((rs, n) -> {
                        rules.computeIfAbsent(new ServiceId(rs.getObject(1, UUID.class)), k -> new ArrayList<>())
                                .add(new AlertMatchRule(rs.getString(2), rs.getString(3)));
                        return 0;
                    }).list();
        }
        return new Children(deps, runbooks, rules);
    }

    /** Replaces the dependency edges of one service. */
    public void replaceDependencies(OrgId org, ServiceId service, Collection<ServiceId> dependsOn) {
        jdbc.sql("delete from catalog_dependency where org_id = ? and service_id = ?")
                .params(org.value(), service.value()).update();
        for (ServiceId d : dependsOn) {
            jdbc.sql("insert into catalog_dependency (org_id, service_id, depends_on_id) values (?,?,?)")
                    .params(org.value(), service.value(), d.value()).update();
        }
    }

    /** Replaces the runbook links of one service; {@code links} carry their final ids and positions. */
    public void replaceRunbooks(OrgId org, ServiceId service, List<RunbookLink> links) {
        jdbc.sql("delete from catalog_runbook where org_id = ? and service_id = ?")
                .params(org.value(), service.value()).update();
        for (RunbookLink l : links) {
            jdbc.sql("insert into catalog_runbook (id, org_id, service_id, sort_order, title, url) values (?,?,?,?,?,?)")
                    .params(l.id().value(), org.value(), service.value(), l.position(), l.title(), l.url()).update();
        }
    }

    public void replaceRules(OrgId org, ServiceId service, List<AlertMatchRule> rules) {
        jdbc.sql("delete from catalog_alert_rule where org_id = ? and service_id = ?")
                .params(org.value(), service.value()).update();
        int pos = 0;
        for (AlertMatchRule r : rules) {
            jdbc.sql("insert into catalog_alert_rule (org_id, service_id, sort_order, label_key, label_value) "
                    + "values (?,?,?,?,?)").params(org.value(), service.value(), pos++, r.labelKey(), r.labelValue()).update();
        }
    }

    /** Edges between ACTIVE services of the organisation (the graph snapshot). */
    public List<Edge> activeEdges(OrgId org) {
        return jdbc.sql("select d.service_id, d.depends_on_id from catalog_dependency d "
                + "join catalog_service a on a.id = d.service_id join catalog_service b on b.id = d.depends_on_id "
                + "where d.org_id = ? and a.status = 'ACTIVE' and b.status = 'ACTIVE'")
                .params(org.value()).query((rs, n) -> new Edge(new ServiceId(rs.getObject(1, UUID.class)),
                        new ServiceId(rs.getObject(2, UUID.class)))).list();
    }

    // ------------------------------------------------------------------ mapping

    private static ServiceRow row(ResultSet rs) throws SQLException {
        String tool = rs.getString("oncall_tool");
        OnCallReference ref = tool == null ? null
                : new OnCallReference(OnCallTool.valueOf(tool), rs.getString("oncall_external_id"),
                        rs.getString("oncall_policy_id"));
        String tier = rs.getString("tier");
        return new ServiceRow(new ServiceId(rs.getObject("id", UUID.class)), new OrgId(rs.getObject("org_id", UUID.class)),
                rs.getString("service_key"), rs.getString("name"), new TeamId(rs.getObject("owning_team_id", UUID.class)),
                tier == null ? null : Tier.valueOf(tier), ref, ServiceStatus.valueOf(rs.getString("status")),
                rs.getBoolean("owner_missing"), rs.getLong("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
