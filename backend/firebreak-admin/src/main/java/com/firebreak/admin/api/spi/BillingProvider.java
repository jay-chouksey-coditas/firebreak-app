package com.firebreak.admin.api.spi;

import com.firebreak.admin.api.Plan;
import com.firebreak.common.OrgId;
import java.net.URI;

/**
 * Implemented by integrations (for example Stripe Billing). The provider is the source of truth for the
 * subscription and seat count (decision A1); results come back through {@code SubscriptionSync}.
 */
public interface BillingProvider {

    URI checkoutUrl(OrgId org, Plan plan, int seats);

    void requestSeatQuantity(OrgId org, int seats);

    void requestPlanChange(OrgId org, Plan plan);

    URI portalUrl(OrgId org);
}
