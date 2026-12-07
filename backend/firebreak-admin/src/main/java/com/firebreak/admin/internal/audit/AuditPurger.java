package com.firebreak.admin.internal.audit;

import com.firebreak.common.OrgId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The only place audit entries are deleted (retention, NFR-07). It removes the oldest entries of one organisation
 * and records the hash of the last removed one as a checkpoint, so the chain that remains still verifies.
 */
@Component
public class AuditPurger {

    private final JdbcClient jdbc;
    private final TransactionOperations tx;
    private final Clock clock;
    private final AuditStore store;

    public AuditPurger(JdbcClient jdbc, TransactionOperations tx, Clock clock, AuditStore store) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.store = store;
    }

    /**
     * Deletes entries strictly older than {@code retentionDays} (an entry exactly that old is kept). Only a leading
     * run of the chain is removed: it stops at the first entry that is still within retention, so a late-arriving
     * old entry behind a newer one stays until the newer one expires. That keeps the chain contiguous.
     *
     * @return the number of entries deleted
     */
    public int purge(OrgId org, int retentionDays) {
        if (retentionDays < 1) {
            throw new IllegalArgumentException("retentionDays must be at least 1");
        }
        Instant cutoff = AuditChain.storedPrecision(Instant.now(clock).minus(Duration.ofDays(retentionDays)));
        OffsetDateTime cutoffAt = OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC);
        return tx.execute(status -> {
            store.ensureHead(org);
            store.lockHead(org); // no append runs while the prefix is removed

            Long firstKept = jdbc.sql("select min(seq) from audit_entry where org_id = ? and occurred_at >= ?")
                    .params(org.value(), cutoffAt).query(Long.class).optional().orElse(null);
            Long highest = jdbc.sql("select max(seq) from audit_entry where org_id = ?")
                    .params(org.value()).query(Long.class).optional().orElse(null);
            Long lowest = jdbc.sql("select min(seq) from audit_entry where org_id = ?")
                    .params(org.value()).query(Long.class).optional().orElse(null);
            if (highest == null) {
                return 0;
            }
            long upTo = firstKept == null ? highest : firstKept - 1;
            if (upTo < lowest) {
                return 0; // the oldest entry is still within retention
            }
            AuditStore.PurgeCheckpoint cp = jdbc.sql("select seq, hash from audit_entry where org_id = ? and seq = ?")
                    .params(org.value(), upTo)
                    .query((rs, n) -> new AuditStore.PurgeCheckpoint(rs.getLong("seq"), rs.getString("hash"))).single();
            int deleted = jdbc.sql("delete from audit_entry where org_id = ? and seq <= ?")
                    .params(org.value(), upTo).update();
            int updated = jdbc.sql("update audit_purge_checkpoint set last_seq = ?, last_hash = ? where org_id = ?")
                    .params(cp.lastSeq(), cp.lastHash(), org.value()).update();
            if (updated == 0) {
                jdbc.sql("insert into audit_purge_checkpoint (org_id, last_seq, last_hash) values (?,?,?)")
                        .params(org.value(), cp.lastSeq(), cp.lastHash()).update();
            }
            return deleted;
        });
    }

    public Optional<AuditStore.PurgeCheckpoint> checkpoint(OrgId org) {
        return store.checkpoint(org);
    }
}
