package com.firebreak.admin.api;

/**
 * How long data is kept. {@code incidentDataRetentionDays == null} means indefinitely (the default, NFR-11).
 * Audit entries are kept for at least 365 days (NFR-07); more than that is a Paid feature.
 */
public record RetentionPolicy(Integer incidentDataRetentionDays, int auditRetentionDays) {

    public static final int MIN_AUDIT_RETENTION_DAYS = 365;

    public RetentionPolicy {
        if (incidentDataRetentionDays != null && incidentDataRetentionDays < 1) {
            throw new IllegalArgumentException("incidentDataRetentionDays must be at least 1 or null");
        }
        if (auditRetentionDays < MIN_AUDIT_RETENTION_DAYS) {
            throw new IllegalArgumentException("auditRetentionDays must be at least " + MIN_AUDIT_RETENTION_DAYS);
        }
    }

    public static RetentionPolicy defaults() {
        return new RetentionPolicy(null, MIN_AUDIT_RETENTION_DAYS);
    }

    public boolean incidentDataKeptIndefinitely() {
        return incidentDataRetentionDays == null;
    }
}
