package com.firebreak.admin.internal.plan;

import com.firebreak.admin.api.Feature;
import com.firebreak.admin.api.Plan;

/** What each plan includes (specs 3.4). Core features are on both plans and are not modelled here. */
public final class EntitlementTable {

    /** One status page in MVP and v1 on both plans (decision A5). */
    public static final int MAX_STATUS_PAGES = 1;

    public static final int FREE_AUDIT_RETENTION_DAYS = 365;

    private EntitlementTable() {}

    public static boolean has(Plan plan, Feature feature) {
        return plan == Plan.PAID;
    }

    public static int maxStatusPages(Plan plan) {
        return MAX_STATUS_PAGES;
    }

    /** 365 days on Free; unbounded on Paid (EXTENDED_AUDIT_RETENTION). */
    public static int maxAuditRetentionDays(Plan plan) {
        return has(plan, Feature.EXTENDED_AUDIT_RETENTION) ? Integer.MAX_VALUE : FREE_AUDIT_RETENTION_DAYS;
    }
}
