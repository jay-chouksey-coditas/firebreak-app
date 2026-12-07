package com.firebreak.timeline.internal.persistence;

import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.timeline.api.AnnotationId;
import com.firebreak.timeline.api.Origin;
import com.firebreak.timeline.api.TimelineEntryId;
import com.firebreak.timeline.api.TimelineEntryType;
import com.firebreak.timeline.api.TimelineFilter;
import com.firebreak.timeline.internal.domain.Annotation;
import com.firebreak.timeline.internal.domain.TimelineEntry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores timeline entries (JdbcClient, portable SQL). Every method that writes expects to run inside the caller's
 * transaction: the per-incident sequence row is locked until it commits.
 */
@Component
public class TimelineEntryRepository {

    /** The stored entry (with its sequence), and whether an entry with the same dedupe key already existed. */
    public record InsertResult(TimelineEntry entry, boolean duplicate) {
    }

    private static final String COLUMNS = "id, org_id, incident_id, sequence, type, origin, occurred_at, recorded_at, actor, title, body, "
            + "payload, source_event, dedupe_key, backdated, retracted, retracted_by, retracted_at, retract_reason, edited_at, edited_by, "
            + "version, changed_at";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final RowMapper<TimelineEntry.Snapshot> MAPPER;

    public TimelineEntryRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.MAPPER = rowMapper();
    }

    // ---- insert ----

    /**
     * Stores a new entry and gives it the next sequence of its incident. The sequence row is locked first and kept until the
     * transaction ends, so concurrent inserts of one incident run one after the other: sequences are strictly increasing and
     * the duplicate check below cannot race (an INSERT that lost a unique-key race would abort a PostgreSQL transaction).
     * An entry with a dedupe key that already exists is not stored; the existing one is returned (T7).
     */
    public InsertResult insert(TimelineEntry entry) {
        long last = lockSequence(entry.incidentId());
        if (entry.dedupeKey() != null) {
            Optional<TimelineEntry> existing = findByDedupeKey(entry.incidentId(), entry.dedupeKey());
            if (existing.isPresent()) {
                return new InsertResult(existing.get(), true);
            }
        }
        long next = last + 1;
        jdbc.sql("update timeline_incident_sequence set last_seq = :seq where incident_id = :incident")
                .param("seq", next).param("incident", entry.incidentId().value()).update();
        entry.assignSequence(next);
        jdbc.sql("insert into timeline_entry (" + COLUMNS + ", evidence_id) values (:id, :org, :incident, :sequence, :type, :origin, :occurredAt, "
                + ":recordedAt, :actor, :title, :body, :payload, :sourceEvent, :dedupeKey, :backdated, :retracted, :retractedBy, :retractedAt, "
                + ":retractReason, :editedAt, :editedBy, :version, :changedAt, :evidenceId)")
                .param("id", entry.id().value()).param("org", entry.orgId().value()).param("incident", entry.incidentId().value())
                .param("sequence", entry.sequence()).param("type", entry.type().name()).param("origin", entry.origin().name())
                .param("occurredAt", Sql.at(entry.occurredAt())).param("recordedAt", Sql.at(entry.recordedAt()))
                .param("actor", Sql.encode(entry.actor())).param("title", entry.title()).param("body", entry.body())
                .param("payload", json.writeValueAsString(entry.payload())).param("sourceEvent", entry.sourceEvent())
                .param("dedupeKey", entry.dedupeKey()).param("backdated", entry.backdated()).param("retracted", entry.retracted())
                .param("retractedBy", Sql.encode(entry.retractedBy())).param("retractedAt", Sql.at(entry.retractedAt()))
                .param("retractReason", entry.retractReason()).param("editedAt", Sql.at(entry.editedAt()))
                .param("editedBy", Sql.encode(entry.editedBy())).param("version", entry.version())
                .param("changedAt", Sql.at(entry.changedAt())).param("evidenceId", entry.evidenceId()).update();
        return new InsertResult(entry, false);
    }

    private long lockSequence(IncidentId incident) {
        jdbc.sql("insert into timeline_incident_sequence (incident_id, last_seq) values (:incident, 0) on conflict (incident_id) do nothing")
                .param("incident", incident.value()).update();
        return jdbc.sql("select last_seq from timeline_incident_sequence where incident_id = :incident for update")
                .param("incident", incident.value()).query(Long.class).single();
    }

    // ---- update ----

    /**
     * Writes the changed state of an entry. {@code expectedVersion} is the version the caller loaded; when another change got
     * in between (the entry then has another version) nothing is written.
     *
     * @throws ConflictException when the stored version is not {@code expectedVersion}
     */
    public void save(TimelineEntry e, long expectedVersion) {
        int n = jdbc.sql("update timeline_entry set occurred_at = :occurredAt, title = :title, body = :body, payload = :payload, "
                + "backdated = :backdated, retracted = :retracted, retracted_by = :retractedBy, retracted_at = :retractedAt, "
                + "retract_reason = :retractReason, edited_at = :editedAt, edited_by = :editedBy, version = :version, changed_at = :changedAt "
                + "where id = :id and version = :expected")
                .param("occurredAt", Sql.at(e.occurredAt())).param("title", e.title()).param("body", e.body())
                .param("payload", json.writeValueAsString(e.payload())).param("backdated", e.backdated()).param("retracted", e.retracted())
                .param("retractedBy", Sql.encode(e.retractedBy())).param("retractedAt", Sql.at(e.retractedAt()))
                .param("retractReason", e.retractReason()).param("editedAt", Sql.at(e.editedAt()))
                .param("editedBy", Sql.encode(e.editedBy())).param("version", e.version()).param("changedAt", Sql.at(e.changedAt()))
                .param("id", e.id().value()).param("expected", expectedVersion).update();
        if (n == 0) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The entry was changed by someone else. Reload it and try again.");
        }
    }

    public void addAnnotation(TimelineEntry entry, Annotation a) {
        jdbc.sql("insert into timeline_annotation (id, entry_id, author, text, created_at, edited_at) values (:id, :entry, :author, :text, :createdAt, :editedAt)")
                .param("id", a.id().value()).param("entry", entry.id().value()).param("author", a.author().value()).param("text", a.text())
                .param("createdAt", Sql.at(a.createdAt())).param("editedAt", Sql.at(a.editedAt())).update();
        touch(entry);
    }

    public void updateAnnotation(TimelineEntry entry, Annotation a) {
        jdbc.sql("update timeline_annotation set text = :text, edited_at = :editedAt where id = :id")
                .param("text", a.text()).param("editedAt", Sql.at(a.editedAt())).param("id", a.id().value()).update();
        touch(entry);
    }

    private void touch(TimelineEntry entry) {
        jdbc.sql("update timeline_entry set changed_at = :changedAt where id = :id")
                .param("changedAt", Sql.at(entry.changedAt())).param("id", entry.id().value()).update();
    }

    // ---- reads ----

    public Optional<TimelineEntry> findById(IncidentId incident, TimelineEntryId id) {
        return load("select " + COLUMNS + " from timeline_entry where id = :id and incident_id = :incident", id, incident, false);
    }

    /** Same, with the row locked until the end of the transaction, so a change cannot interleave with another. */
    public Optional<TimelineEntry> findByIdForUpdate(IncidentId incident, TimelineEntryId id) {
        return load("select " + COLUMNS + " from timeline_entry where id = :id and incident_id = :incident for update", id, incident, true);
    }

    private Optional<TimelineEntry> load(String sql, TimelineEntryId id, IncidentId incident, boolean forUpdate) {
        List<TimelineEntry.Snapshot> rows = jdbc.sql(sql).param("id", id.value()).param("incident", incident.value()).query(MAPPER).list();
        return attach(rows).stream().findFirst();
    }

    public Optional<TimelineEntry> findByDedupeKey(IncidentId incident, String dedupeKey) {
        List<TimelineEntry.Snapshot> rows = jdbc.sql("select " + COLUMNS + " from timeline_entry where incident_id = :incident and dedupe_key = :key")
                .param("incident", incident.value()).param("key", dedupeKey).query(MAPPER).list();
        return attach(rows).stream().findFirst();
    }

    /** The evidence entries of an organisation that show this evidence (normally one), locked for update. */
    public List<TimelineEntry> findByEvidenceId(OrgId org, String evidenceId) {
        List<TimelineEntry.Snapshot> rows = jdbc.sql("select " + COLUMNS + " from timeline_entry where org_id = :org and evidence_id = :evidence for update")
                .param("org", org.value()).param("evidence", evidenceId).query(MAPPER).list();
        return attach(rows);
    }

    /**
     * One page after {@code after} (exclusive) in display order, ascending or descending, at most {@code limit + 1} rows so the
     * caller can tell whether there is a next page.
     */
    public List<TimelineEntry> findPage(IncidentId incident, TimelineFilter filter, CursorCodec.Cursor after, int limit, boolean ascending) {
        Query q = query(incident, filter);
        if (after != null) {
            String op = ascending ? ">" : "<";
            q.where.add("(occurred_at " + op + " :cursorAt or (occurred_at = :cursorAt and sequence " + op + " :cursorSeq))");
            q.params.put("cursorAt", Sql.at(after.occurredAt()));
            q.params.put("cursorSeq", after.sequence());
        }
        String dir = ascending ? "asc" : "desc";
        String sql = "select " + COLUMNS + " from timeline_entry where " + String.join(" and ", q.where) + " order by occurred_at " + dir
                + ", sequence " + dir + " limit " + (limit + 1);
        return attach(jdbc.sql(sql).params(q.params).query(MAPPER).list());
    }

    public List<TimelineEntry> findAll(IncidentId incident, TimelineFilter filter) {
        Query q = query(incident, filter);
        String sql = "select " + COLUMNS + " from timeline_entry where " + String.join(" and ", q.where) + " order by occurred_at asc, sequence asc";
        return attach(jdbc.sql(sql).params(q.params).query(MAPPER).list());
    }

    public long count(IncidentId incident) {
        return jdbc.sql("select count(*) from timeline_entry where incident_id = :incident").param("incident", incident.value()).query(Long.class).single();
    }

    private record Query(List<String> where, Map<String, Object> params) {
    }

    private static Query query(IncidentId incident, TimelineFilter f) {
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        where.add("incident_id = :incident");
        params.put("incident", incident.value());
        if (!f.types().isEmpty()) {
            where.add("type in (:types)");
            params.put("types", f.types().stream().map(TimelineEntryType::name).toList());
        }
        if (!f.origins().isEmpty()) {
            where.add("origin in (:origins)");
            params.put("origins", f.origins().stream().map(Origin::name).toList());
        }
        if (f.from() != null) {
            where.add("occurred_at >= :from");
            params.put("from", Sql.at(f.from()));
        }
        if (f.to() != null) {
            where.add("occurred_at <= :to");
            params.put("to", Sql.at(f.to()));
        }
        if (f.changedSince() != null) {
            where.add("changed_at > :since");
            params.put("since", Sql.at(f.changedSince()));
        }
        if (!f.includeRetracted() && f.changedSince() == null) {
            where.add("retracted = false");
        }
        if (!f.includeOther()) {
            where.add("type <> 'OTHER'");
        }
        return new Query(where, params);
    }

    // ---- mapping ----

    @SuppressWarnings("unchecked")
    private RowMapper<TimelineEntry.Snapshot> rowMapper() {
        return (rs, n) -> {
        Map<String, Object> payload;
        try {
            payload = json.readValue(rs.getString("payload"), LinkedHashMap.class);
        } catch (RuntimeException e) {
            payload = new LinkedHashMap<>();
        }
        return new TimelineEntry.Snapshot(new TimelineEntryId(Sql.uuid(rs, "id")), new OrgId(Sql.uuid(rs, "org_id")),
                new IncidentId(Sql.uuid(rs, "incident_id")), rs.getLong("sequence"), TimelineEntryType.valueOf(rs.getString("type")),
                Origin.valueOf(rs.getString("origin")), Sql.instant(rs, "occurred_at"), Sql.instant(rs, "recorded_at"),
                Sql.decode(rs.getString("actor")), rs.getString("title"), rs.getString("body"), payload, rs.getString("source_event"),
                rs.getString("dedupe_key"), rs.getBoolean("backdated"), rs.getBoolean("retracted"), Sql.decode(rs.getString("retracted_by")),
                Sql.instant(rs, "retracted_at"), rs.getString("retract_reason"), Sql.instant(rs, "edited_at"),
                Sql.decode(rs.getString("edited_by")), rs.getLong("version"), Sql.instant(rs, "changed_at"), List.of());
        };
    }

    /** Loads the annotations of all given entries in one query and builds the entries. */
    private List<TimelineEntry> attach(List<TimelineEntry.Snapshot> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = rows.stream().map(s -> s.id().value()).toList();
        Map<UUID, List<Annotation>> byEntry = new HashMap<>();
        jdbc.sql("select id, entry_id, author, text, created_at, edited_at from timeline_annotation where entry_id in (:ids) order by created_at, id")
                .param("ids", ids).query((rs, n) -> {
                    byEntry.computeIfAbsent(Sql.uuid(rs, "entry_id"), k -> new ArrayList<>()).add(new Annotation(new AnnotationId(Sql.uuid(rs, "id")),
                            new UserId(Sql.uuid(rs, "author")), rs.getString("text"), Sql.instant(rs, "created_at"), Sql.instant(rs, "edited_at")));
                    return null;
                }).list();
        List<TimelineEntry> out = new ArrayList<>(rows.size());
        for (TimelineEntry.Snapshot s : rows) {
            List<Annotation> a = byEntry.getOrDefault(s.id().value(), List.of());
            out.add(TimelineEntry.restore(new TimelineEntry.Snapshot(s.id(), s.orgId(), s.incidentId(), s.sequence(), s.type(), s.origin(),
                    s.occurredAt(), s.recordedAt(), s.actor(), s.title(), s.body(), s.payload(), s.sourceEvent(), s.dedupeKey(), s.backdated(),
                    s.retracted(), s.retractedBy(), s.retractedAt(), s.retractReason(), s.editedAt(), s.editedBy(), s.version(), s.changedAt(), a)));
        }
        return out;
    }
}
