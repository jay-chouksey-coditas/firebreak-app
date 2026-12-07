package com.firebreak.admin.api;

import com.firebreak.common.OrgId;
import java.time.Instant;

/** Called by integrations on billing-provider webhooks. The only write path for plan and purchased seats (A1). */
public interface SubscriptionSync {

    /** Idempotent; ignores an older {@code effectiveAt}; publishes PlanChanged when the plan or seat count changes. */
    void applySubscription(OrgId org, Plan plan, Integer purchasedSeats, String subscriptionRef, Instant effectiveAt);
}
