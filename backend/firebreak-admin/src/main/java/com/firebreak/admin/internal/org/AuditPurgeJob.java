package com.firebreak.admin.internal.org;

import com.firebreak.admin.internal.audit.AuditPurger;
import com.firebreak.common.OrgId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Applies each organisation's audit retention. Only audit entries are touched: other modules purge their own data
 * when they see {@code RetentionPolicyChanged} (NFR-11). The app module schedules {@link #run()}.
 */
@Component
public class AuditPurgeJob {

    private static final Logger log = LoggerFactory.getLogger(AuditPurgeJob.class);

    private final OrgRepository orgs;
    private final AuditPurger purger;

    AuditPurgeJob(OrgRepository orgs, AuditPurger purger) {
        this.orgs = orgs;
        this.purger = purger;
    }

    /** @return total entries deleted. One organisation failing does not stop the others. */
    public int run() {
        int total = 0;
        for (OrgId id : orgs.allIds()) {
            try {
                total += purgeOne(id);
            } catch (RuntimeException e) {
                log.error("Audit purge failed for organisation {}", id.value(), e);
            }
        }
        return total;
    }

    int purgeOne(OrgId id) {
        return orgs.find(id)
                .map(o -> purger.purge(id, o.effectiveRetention().auditRetentionDays()))
                .orElse(0);
    }
}
