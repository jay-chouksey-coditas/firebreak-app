package com.firebreak.admin.internal.audit;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Persistence for audit entries. Insert and select only: there is deliberately no update or delete here (the
 * retention purge, task ADM-T07, is the one allowed exception and lives in its own class).
 */
@Repository
public class AuditStore {

    /** Position of an organisation's chain: the hash the next entry must follow and its sequence number. */
    public record ChainHead(String lastHash, long nextSeq) {}

    /** Where the next page of a listing starts: strictly older than this (occurredAt, id). */
    public record Cursor(Instant occurredAt, UUID id) {}

    private static final String COLUMNS = "id, org_id, seq, event_id, actor_type, actor_ref, entity_type, entity_id, "
            + "action, before_json, after_json, occurred_at, recorded_at, prev_hash, hash";

    private final JdbcClient jdbc;

    public AuditStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates the organisation's chain head if missing. Safe under concurrency. */
    public void ensureHead(OrgId org) {
        jdbc.sql("insert into audit_chain_head (org_id, last_hash, next_seq) values (?, ?, 0) on conflict do nothing")
                .params(org.value(), AuditChain.GENESIS)
                .update();
    }

    /** Locks the head row until the surrounding transaction ends, so appends for one org run one at a time. */
    public ChainHead lockHead(OrgId org) {
        return jdbc.sql("select last_hash, next_seq from audit_chain_head where org_id = ? for update")
                .params(org.value())
                .query((rs, n) -> new ChainHead(rs.getString("last_hash"), rs.getLong("next_seq")))
                .single();
    }

    public void advanceHead(OrgId org, String lastHash, long nextSeq) {
        jdbc.sql("update audit_chain_head set last_hash = ?, next_seq = ? where org_id = ?")
                .params(lastHash, nextSeq, org.value())
                .update();
    }

    public boolean existsEvent(OrgId org, UUID eventId) {
        return jdbc.sql("select count(*) from audit_entry where org_id = ? and event_id = ?")
                .params(org.value(), eventId)
                .query(Long.class).single() > 0;
    }

    public void insert(AuditEntry e) {
        jdbc.sql("insert into audit_entry (" + COLUMNS + ") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(e.id(), e.orgId().value(), e.seq(), e.eventId(), ActorCodec.type(e.actor()),
                        ActorCodec.ref(e.actor()), e.entityType(), e.entityId(), e.action().name(), e.before(),
                        e.after(), at(e.occurredAt()), at(e.recordedAt()), e.prevHash(), e.hash())
                .update();
    }

    /** Newest first by (occurredAt, id), at most {@code limit} rows, strictly after {@code cursor} if given. */
    public List<AuditEntry> find(OrgId org, AuditQuery q, Cursor cursor, int limit) {
        StringBuilder sql = new StringBuilder("select " + COLUMNS + " from audit_entry where org_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(org.value());
        if (q.entityType() != null) {
            sql.append(" and entity_type = ?");
            params.add(q.entityType());
        }
        if (q.entityId() != null) {
            sql.append(" and entity_id = ?");
            params.add(q.entityId());
        }
        if (q.actorId() != null) {
            sql.append(" and actor_ref = ?");
            params.add(q.actorId());
        }
        if (q.action() != null) {
            sql.append(" and action = ?");
            params.add(q.action().name());
        }
        if (q.from() != null) {
            sql.append(" and occurred_at >= ?");
            params.add(at(AuditChain.storedPrecision(q.from())));
        }
        if (q.to() != null) {
            sql.append(" and occurred_at <= ?");
            params.add(at(AuditChain.storedPrecision(q.to())));
        }
        if (cursor != null) {
            sql.append(" and (occurred_at < ? or (occurred_at = ? and id < ?))");
            params.add(at(cursor.occurredAt()));
            params.add(at(cursor.occurredAt()));
            params.add(cursor.id());
        }
        sql.append(" order by occurred_at desc, id desc limit ").append(limit);
        return jdbc.sql(sql.toString()).params(params).query(AuditStore::map).list();
    }

    /** Hash of the last entry removed by the retention purge, if any purge has run. */
    public record PurgeCheckpoint(long lastSeq, String lastHash) {}

    public java.util.Optional<PurgeCheckpoint> checkpoint(OrgId org) {
        return jdbc.sql("select last_seq, last_hash from audit_purge_checkpoint where org_id = ?")
                .params(org.value())
                .query((rs, n) -> new PurgeCheckpoint(rs.getLong("last_seq"), rs.getString("last_hash")))
                .optional();
    }

    /** The whole chain of one organisation in chain order, for verification. */
    public List<AuditEntry> chain(OrgId org) {
        return jdbc.sql("select " + COLUMNS + " from audit_entry where org_id = ? order by seq")
                .params(org.value())
                .query(AuditStore::map)
                .list();
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static AuditEntry map(ResultSet rs, int rowNum) throws SQLException {
        return new AuditEntry(
                rs.getObject("id", UUID.class),
                new OrgId(rs.getObject("org_id", UUID.class)),
                rs.getLong("seq"),
                rs.getObject("event_id", UUID.class),
                ActorCodec.decode(rs.getString("actor_type"), rs.getString("actor_ref")),
                rs.getString("entity_type"),
                rs.getString("entity_id"),
                AuditEvent.Action.valueOf(rs.getString("action")),
                rs.getString("before_json"),
                rs.getString("after_json"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getObject("recorded_at", OffsetDateTime.class).toInstant(),
                rs.getString("prev_hash"),
                rs.getString("hash"));
    }
}
