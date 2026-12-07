package com.firebreak.admin.internal.org;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.time.ZoneId;

/**
 * An organisation as stored. {@code retention} is what the admin chose; while the plan is FREE the audit retention
 * actually applied is capped at 365 days (G-25), see {@link #effectiveRetention()}.
 */
public record Organisation(OrgId id, String name, ZoneId timeZone, Plan plan, Integer purchasedSeats,
        RetentionPolicy retention, Instant createdAt) {

    public RetentionPolicy effectiveRetention() {
        if (plan == Plan.FREE && retention.auditRetentionDays() > RetentionPolicy.MIN_AUDIT_RETENTION_DAYS) {
            return new RetentionPolicy(retention.incidentDataRetentionDays(), RetentionPolicy.MIN_AUDIT_RETENTION_DAYS);
        }
        return retention;
    }
}
