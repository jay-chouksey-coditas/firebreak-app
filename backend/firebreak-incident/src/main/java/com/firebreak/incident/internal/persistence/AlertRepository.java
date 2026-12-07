package com.firebreak.incident.internal.persistence;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.AlertSource;
import com.firebreak.incident.api.AlertState;
import com.firebreak.incident.api.AlertView;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * SQL of alerts. {@code open_key} (source and fingerprint) is set while the alert incident is open and cleared when
 * that incident is CLOSED or DECLINED; its unique constraint settles parallel deliveries of the same alert.
 */
@Repository
public class AlertRepository {

    private static final String COLS = "id, source, fingerprint, title, state, source_url, labels_json, service_ids, incident_id, "
            + "first_seen_at, last_seen_at, resolved_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AlertRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public static String openKey(AlertSource source, String fingerprint) {
        return source.name() + "|" + fingerprint;
    }

    /** The alert with this source and fingerprint whose incident is still open, if any. */
    public Optional<AlertView> findOpen(OrgId org, AlertSource source, String fingerprint) {
        return jdbc.sql("select " + COLS + " from incident_alert where org_id = ? and open_key = ?")
                .params(org.value(), openKey(source, fingerprint)).query((rs, n) -> view(rs)).optional();
    }

    /** @throws org.springframework.dao.DuplicateKeyException when an open alert with the same source and fingerprint exists */
    public void insert(OrgId org, AlertView a, String description, String payloadJson) {
        jdbc.sql("insert into incident_alert (id, org_id, source, fingerprint, title, description, state, source_url, labels_json, "
                + "payload_json, service_ids, incident_id, first_seen_at, last_seen_at, resolved_at, open_key) "
                + "values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(a.id().value(), org.value(), a.source().name(), a.fingerprint(), a.title(), description, a.state().name(),
                        a.sourceUrl() == null ? null : a.sourceUrl().toString(), json.writeValueAsString(a.labels()), payloadJson,
                        json.writeValueAsString(a.serviceIds().stream().map(s -> s.value().toString()).sorted().toList()),
                        a.incidentId().value(), Sql.at(a.firstSeenAt()), Sql.at(a.lastSeenAt()), Sql.at(a.resolvedAt()),
                        openKey(a.source(), a.fingerprint()))
                .update();
    }

    public void updateState(AlertId id, AlertState state, Instant lastSeenAt, Instant resolvedAt) {
        jdbc.sql("update incident_alert set state = ?, last_seen_at = ?, resolved_at = ? where id = ?")
                .params(state.name(), Sql.at(lastSeenAt), Sql.at(resolvedAt), id.value()).update();
    }

    public List<AlertView> byIncident(IncidentId incident) {
        return jdbc.sql("select " + COLS + " from incident_alert where incident_id = ? order by first_seen_at, id")
                .params(incident.value()).query((rs, n) -> view(rs)).list();
    }

    public Map<IncidentId, List<AlertView>> byIncidents(Collection<IncidentId> incidents) {
        Map<IncidentId, List<AlertView>> out = new HashMap<>();
        List<UUID> ids = incidents.stream().map(IncidentId::value).toList();
        for (int i = 0; i < ids.size(); i += 500) {
            jdbc.sql("select " + COLS + " from incident_alert where incident_id in (:ids) order by first_seen_at, id")
                    .param("ids", ids.subList(i, Math.min(ids.size(), i + 500)))
                    .query((rs, n) -> {
                        AlertView v = view(rs);
                        out.computeIfAbsent(v.incidentId(), k -> new ArrayList<>()).add(v);
                        return 1;
                    }).list();
        }
        return out;
    }

    /** Moves every alert of one incident to another; returns the moved ids in a stable order. */
    public List<AlertId> moveAll(IncidentId from, IncidentId to) {
        List<AlertId> ids = byIncident(from).stream().map(AlertView::id).toList();
        jdbc.sql("update incident_alert set incident_id = ? where incident_id = ?").params(to.value(), from.value()).update();
        return ids;
    }

    /** The incident is CLOSED or DECLINED: a later alert with the same fingerprint starts a new triage item. */
    public void releaseOpenKeys(IncidentId incident) {
        jdbc.sql("update incident_alert set open_key = null where incident_id = ?").params(incident.value()).update();
    }

    private AlertView view(ResultSet rs) throws SQLException {
        String url = rs.getString("source_url");
        Map<String, String> labels = json.readValue(rs.getString("labels_json"), new TypeReference<Map<String, String>>() { });
        List<String> services = json.readValue(rs.getString("service_ids"), new TypeReference<List<String>>() { });
        Set<ServiceId> serviceIds = new java.util.LinkedHashSet<>();
        services.forEach(s -> serviceIds.add(new ServiceId(UUID.fromString(s))));
        return new AlertView(new AlertId(Sql.uuid(rs, "id")), AlertSource.valueOf(rs.getString("source")), rs.getString("fingerprint"),
                rs.getString("title"), AlertState.valueOf(rs.getString("state")), url == null ? null : URI.create(url), labels,
                serviceIds, new IncidentId(Sql.uuid(rs, "incident_id")), Sql.instant(rs, "first_seen_at"),
                Sql.instant(rs, "last_seen_at"), Sql.instant(rs, "resolved_at"));
    }
}
