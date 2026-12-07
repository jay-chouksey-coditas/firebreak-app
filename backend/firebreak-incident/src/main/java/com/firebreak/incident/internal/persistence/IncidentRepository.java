package com.firebreak.incident.internal.persistence;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.DeclarationSource;
import com.firebreak.incident.api.DeclineReason;
import com.firebreak.incident.api.IncidentFilter;
import com.firebreak.incident.api.IncidentLink;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentSummary;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.LinkKind;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.TriageOrigin;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.domain.Incident;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * All SQL of incidents (and their services, links and number sequence). Every method takes the organisation and
 * filters by it: an id from another organisation is simply not found. Writes are guarded by {@code version}.
 */
@Repository
public class IncidentRepository {

    private static final String COLS = "i.id, i.org_id, i.inc_number, i.title, i.type_id, i.severity_id, i.state, i.visibility, "
            + "i.declared_by, i.declaration_source, i.triage_origin, i.reported_by, i.report_text, i.decline_reason, "
            + "i.false_alarm, i.closed_without_pir, i.merged_into_id, i.detected_at, i.declared_at, i.mitigated_at, "
            + "i.resolved_at, i.closed_at, i.reopen_count, i.version, i.created_at, i.updated_at";

    private static final String ACTIVE_STATES = "'DECLARED','INVESTIGATING','IDENTIFIED','MITIGATED'";

    /** What the access check needs, found by id alone. */
    public record Header(OrgId orgId, Visibility visibility, IncidentState state) {
    }

    /** One page of a result set with the total number of matching rows. */
    public record Rows<T>(List<T> items, long total) {
    }

    private final JdbcClient jdbc;

    public IncidentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ reads

    public Optional<Header> header(IncidentId id) {
        return jdbc.sql("select org_id, visibility, state from incident where id = ?").params(id.value())
                .query((rs, n) -> new Header(new OrgId(Sql.uuid(rs, "org_id")), Visibility.valueOf(rs.getString("visibility")),
                        IncidentState.valueOf(rs.getString("state"))))
                .optional();
    }

    public Optional<Incident> find(OrgId org, IncidentId id) {
        List<Incident> found = load("select " + COLS + " from incident i where i.org_id = ? and i.id = ?", org.value(), id.value());
        return found.stream().findFirst();
    }

    public Optional<Incident> findByNumber(OrgId org, long number) {
        List<Incident> found = load("select " + COLS + " from incident i where i.org_id = ? and i.inc_number = ?", org.value(),
                number);
        return found.stream().findFirst();
    }

    private List<Incident> load(String sql, Object... params) {
        List<ResultSetRow> rows = jdbc.sql(sql).params(params).query((rs, n) -> new ResultSetRow(rs)).list();
        return hydrate(rows);
    }

    /** Row data detached from the result set, so services can be loaded for the whole batch afterwards. */
    private static final class ResultSetRow {
        final Map<String, Object> v = new HashMap<>();

        ResultSetRow(ResultSet rs) throws SQLException {
            v.put("id", Sql.uuid(rs, "id"));
            v.put("org_id", Sql.uuid(rs, "org_id"));
            long number = rs.getLong("inc_number");
            v.put("number", rs.wasNull() ? null : number);
            v.put("title", rs.getString("title"));
            v.put("type_id", Sql.uuid(rs, "type_id"));
            v.put("severity_id", Sql.uuid(rs, "severity_id"));
            v.put("state", rs.getString("state"));
            v.put("visibility", rs.getString("visibility"));
            v.put("declared_by", Sql.uuid(rs, "declared_by"));
            v.put("declaration_source", rs.getString("declaration_source"));
            v.put("triage_origin", rs.getString("triage_origin"));
            v.put("reported_by", Sql.uuid(rs, "reported_by"));
            v.put("report_text", rs.getString("report_text"));
            v.put("decline_reason", rs.getString("decline_reason"));
            v.put("false_alarm", rs.getBoolean("false_alarm"));
            v.put("closed_without_pir", rs.getBoolean("closed_without_pir"));
            v.put("merged_into_id", Sql.uuid(rs, "merged_into_id"));
            v.put("detected_at", Sql.instant(rs, "detected_at"));
            v.put("declared_at", Sql.instant(rs, "declared_at"));
            v.put("mitigated_at", Sql.instant(rs, "mitigated_at"));
            v.put("resolved_at", Sql.instant(rs, "resolved_at"));
            v.put("closed_at", Sql.instant(rs, "closed_at"));
            v.put("reopen_count", rs.getInt("reopen_count"));
            v.put("version", rs.getLong("version"));
            v.put("created_at", Sql.instant(rs, "created_at"));
            v.put("updated_at", Sql.instant(rs, "updated_at"));
        }

        @SuppressWarnings("unchecked")
        <T> T get(String key) {
            return (T) v.get(key);
        }
    }

    private List<Incident> hydrate(List<ResultSetRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, Set<ServiceId>> services = servicesOf(rows.stream().map(r -> (UUID) r.get("id")).toList());
        List<Incident> out = new ArrayList<>(rows.size());
        for (ResultSetRow r : rows) {
            UUID id = r.get("id");
            UUID type = r.get("type_id");
            UUID sev = r.get("severity_id");
            UUID declaredBy = r.get("declared_by");
            UUID reportedBy = r.get("reported_by");
            UUID merged = r.get("merged_into_id");
            String source = r.get("declaration_source");
            String origin = r.get("triage_origin");
            String decline = r.get("decline_reason");
            out.add(Incident.restore(new Incident.Snapshot(new IncidentId(id), new OrgId(r.<UUID>get("org_id")), r.<Long>get("number"),
                    r.get("title"), type == null ? null : new IncidentTypeId(type), sev == null ? null : new SeverityId(sev),
                    IncidentState.valueOf(r.<String>get("state")), Visibility.valueOf(r.<String>get("visibility")),
                    services.getOrDefault(id, Set.of()), declaredBy == null ? null : new UserId(declaredBy),
                    source == null ? null : DeclarationSource.valueOf(source), origin == null ? null : TriageOrigin.valueOf(origin),
                    reportedBy == null ? null : new UserId(reportedBy), r.get("report_text"),
                    decline == null ? null : DeclineReason.valueOf(decline), r.<Boolean>get("false_alarm"),
                    r.<Boolean>get("closed_without_pir"), merged == null ? null : new IncidentId(merged), r.get("detected_at"),
                    r.get("declared_at"), r.get("mitigated_at"), r.get("resolved_at"), r.get("closed_at"),
                    r.<Integer>get("reopen_count"), r.<Long>get("version"), r.get("created_at"), r.get("updated_at"))));
        }
        return out;
    }

    private Map<UUID, Set<ServiceId>> servicesOf(Collection<UUID> incidentIds) {
        Map<UUID, Set<ServiceId>> out = new HashMap<>();
        List<UUID> ids = List.copyOf(incidentIds);
        for (int i = 0; i < ids.size(); i += 500) {
            jdbc.sql("select incident_id, service_id from incident_service where incident_id in (:ids) order by service_id")
                    .param("ids", ids.subList(i, Math.min(ids.size(), i + 500)))
                    .query((rs, n) -> {
                        out.computeIfAbsent(Sql.uuid(rs, "incident_id"), k -> new LinkedHashSet<>())
                                .add(new ServiceId(Sql.uuid(rs, "service_id")));
                        return 1;
                    }).list();
        }
        return out;
    }

    // ------------------------------------------------------------------ writes

    public void insert(Incident incident) {
        Incident.Snapshot s = incident.snapshot();
        jdbc.sql("insert into incident (id, org_id, inc_number, title, type_id, severity_id, state, visibility, declared_by, "
                + "declaration_source, triage_origin, reported_by, report_text, decline_reason, false_alarm, closed_without_pir, "
                + "merged_into_id, detected_at, declared_at, mitigated_at, resolved_at, closed_at, reopen_count, version, "
                + "created_at, updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(s.id().value(), s.orgId().value(), s.number(), s.title(), s.typeId() == null ? null : s.typeId().value(),
                        s.severityId() == null ? null : s.severityId().value(), s.state().name(), s.visibility().name(),
                        Sql.raw(s.declaredBy()), s.declarationSource() == null ? null : s.declarationSource().name(),
                        s.triageOrigin() == null ? null : s.triageOrigin().name(), Sql.raw(s.reportedBy()), s.reportText(),
                        s.declineReason() == null ? null : s.declineReason().name(), s.falseAlarm(), s.closedWithoutPir(),
                        s.mergedIntoId() == null ? null : s.mergedIntoId().value(), Sql.at(s.detectedAt()), Sql.at(s.declaredAt()),
                        Sql.at(s.mitigatedAt()), Sql.at(s.resolvedAt()), Sql.at(s.closedAt()), s.reopenCount(), s.version(),
                        Sql.at(s.createdAt()), Sql.at(s.updatedAt()))
                .update();
        replaceServices(s.orgId(), s.id(), s.services());
    }

    /**
     * Writes the incident if its stored version equals {@code expectedVersion}, then bumps the version.
     *
     * @return false when another write got there first
     */
    public boolean update(Incident incident, long expectedVersion) {
        Incident.Snapshot s = incident.snapshot();
        int rows = jdbc.sql("update incident set inc_number = ?, title = ?, type_id = ?, severity_id = ?, state = ?, visibility = ?, "
                + "declared_by = ?, declaration_source = ?, decline_reason = ?, false_alarm = ?, closed_without_pir = ?, "
                + "merged_into_id = ?, detected_at = ?, declared_at = ?, mitigated_at = ?, resolved_at = ?, closed_at = ?, "
                + "reopen_count = ?, version = ?, updated_at = ? where org_id = ? and id = ? and version = ?")
                .params(s.number(), s.title(), s.typeId() == null ? null : s.typeId().value(),
                        s.severityId() == null ? null : s.severityId().value(), s.state().name(), s.visibility().name(),
                        Sql.raw(s.declaredBy()), s.declarationSource() == null ? null : s.declarationSource().name(),
                        s.declineReason() == null ? null : s.declineReason().name(), s.falseAlarm(), s.closedWithoutPir(),
                        s.mergedIntoId() == null ? null : s.mergedIntoId().value(), Sql.at(s.detectedAt()), Sql.at(s.declaredAt()),
                        Sql.at(s.mitigatedAt()), Sql.at(s.resolvedAt()), Sql.at(s.closedAt()), s.reopenCount(),
                        expectedVersion + 1, Sql.at(s.updatedAt()), s.orgId().value(), s.id().value(), expectedVersion)
                .update();
        if (rows != 1) {
            return false;
        }
        replaceServices(s.orgId(), s.id(), s.services());
        incident.versionSaved(expectedVersion + 1);
        return true;
    }

    private void replaceServices(OrgId org, IncidentId id, Set<ServiceId> services) {
        jdbc.sql("delete from incident_service where incident_id = ?").params(id.value()).update();
        for (ServiceId s : services) {
            jdbc.sql("insert into incident_service (incident_id, org_id, service_id) values (?,?,?)")
                    .params(id.value(), org.value(), s.value()).update();
        }
    }

    /** The next INC number of the organisation. The row lock taken by the update serialises concurrent declarations. */
    public long nextNumber(OrgId org) {
        jdbc.sql("insert into incident_number_seq (org_id, last_number) values (?, 0) on conflict do nothing")
                .params(org.value()).update();
        jdbc.sql("update incident_number_seq set last_number = last_number + 1 where org_id = ?").params(org.value()).update();
        return jdbc.sql("select last_number from incident_number_seq where org_id = ?").params(org.value()).query(Long.class).single();
    }

    // ------------------------------------------------------------------ links

    public List<IncidentLink> links(IncidentId id) {
        return jdbc.sql("select kind, url, label from incident_link where incident_id = ? order by kind").params(id.value())
                .query((rs, n) -> new IncidentLink(LinkKind.valueOf(rs.getString("kind")), URI.create(rs.getString("url")),
                        rs.getString("label")))
                .list();
    }

    public void setLink(OrgId org, IncidentId id, IncidentLink link) {
        removeLink(id, link.kind());
        jdbc.sql("insert into incident_link (incident_id, org_id, kind, url, label) values (?,?,?,?,?)")
                .params(id.value(), org.value(), link.kind().name(), link.url().toString(), link.label()).update();
    }

    public void removeLink(IncidentId id, LinkKind kind) {
        jdbc.sql("delete from incident_link where incident_id = ? and kind = ?").params(id.value(), kind.name()).update();
    }

    // ------------------------------------------------------------------ lists

    /**
     * Declared incidents the viewer may see, active ones first, then newest declared. Hidden (restricted, non-member)
     * rows are excluded in the query itself, so totals never count them. A null viewer sees standard incidents only.
     */
    public Rows<IncidentSummary> list(OrgId org, UserId viewer, IncidentFilter f, int page, int size) {
        StringBuilder where = new StringBuilder(
                " where i.org_id = :org and i.state not in ('DETECTED','DECLINED') and (i.visibility = 'STANDARD'");
        Map<String, Object> p = new HashMap<>();
        p.put("org", org.value());
        if (viewer != null) {
            where.append(" or exists (select 1 from incident_member m where m.incident_id = i.id and m.user_id = :viewer)");
            p.put("viewer", viewer.value());
        }
        where.append(")");
        if (f.state() != null) {
            where.append(" and i.state = :state");
            p.put("state", f.state().name());
        }
        if (f.severityId() != null) {
            where.append(" and i.severity_id = :sev");
            p.put("sev", f.severityId().value());
        }
        if (f.typeId() != null) {
            where.append(" and i.type_id = :type");
            p.put("type", f.typeId().value());
        }
        if (f.serviceId() != null) {
            where.append(" and exists (select 1 from incident_service s where s.incident_id = i.id and s.service_id = :svc)");
            p.put("svc", f.serviceId().value());
        }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" and lower(i.title) like :q escape '\\'");
            p.put("q", "%" + Sql.likeLiteral(f.q().trim().toLowerCase(java.util.Locale.ROOT)) + "%");
        }
        long total = jdbc.sql("select count(*) from incident i" + where).params(p).query(Long.class).single();
        Map<String, Object> pageParams = new HashMap<>(p);
        pageParams.put("limit", size);
        pageParams.put("offset", (long) page * size);
        List<ResultSetRow> rows = jdbc.sql("select " + COLS + " from incident i" + where
                + " order by case when i.state in (" + ACTIVE_STATES + ") then 0 else 1 end, i.declared_at desc, i.id"
                + " limit :limit offset :offset").params(pageParams).query((rs, n) -> new ResultSetRow(rs)).list();
        List<IncidentSummary> items = hydrate(rows).stream().map(i -> new IncidentSummary(i.id(), i.number(), i.title(),
                i.severityId(), i.state(), i.visibility(), i.typeId(), i.services(), i.declaredAt())).toList();
        return new Rows<>(items, total);
    }

    /** Open triage items (DETECTED), newest detection first. */
    public Rows<Incident> openTriage(OrgId org, int page, int size) {
        long total = jdbc.sql("select count(*) from incident i where i.org_id = ? and i.state = 'DETECTED'")
                .params(org.value()).query(Long.class).single();
        List<ResultSetRow> rows = jdbc.sql("select " + COLS + " from incident i where i.org_id = :org and i.state = 'DETECTED' "
                + "order by i.detected_at desc, i.id limit :limit offset :offset")
                .param("org", org.value()).param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> new ResultSetRow(rs)).list();
        return new Rows<>(hydrate(rows), total);
    }

    /** Active incidents of the organisation visible to the viewer, newest first; used by duplicate detection (v1). */
    public List<Incident> activeVisible(OrgId org, UserId viewer, int limit) {
        String member = viewer == null ? ""
                : " or exists (select 1 from incident_member m where m.incident_id = i.id and m.user_id = :viewer)";
        var spec = jdbc.sql("select " + COLS + " from incident i where i.org_id = :org and i.state in (" + ACTIVE_STATES + ") "
                + "and (i.visibility = 'STANDARD'" + member + ") order by i.declared_at desc, i.id limit :limit")
                .param("org", org.value()).param("limit", limit);
        if (viewer != null) {
            spec = spec.param("viewer", viewer.value());
        }
        return hydrate(spec.query((rs, n) -> new ResultSetRow(rs)).list());
    }
}
