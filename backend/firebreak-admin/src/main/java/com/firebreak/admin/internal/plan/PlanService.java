package com.firebreak.admin.internal.plan;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.spi.BillingProvider;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.internal.seat.SeatPolicy;
import com.firebreak.admin.internal.user.UserService;
import com.firebreak.common.ConflictException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Starts plan changes at the billing provider. Nothing here changes the plan: the provider confirms through
 * {@code SubscriptionSync} (A1). Provider failures never touch the stored plan (NFR-02).
 */
@Service
public class PlanService {

    public static final String DOWNGRADE_SEAT_LIMIT = "DOWNGRADE_SEAT_LIMIT";
    public static final String ALREADY_FREE = "ALREADY_FREE";

    private static final Logger log = LoggerFactory.getLogger(PlanService.class);

    private final OrgService orgs;
    private final UserService users;
    private final BillingProvider billing;
    private final TransactionOperations tx;

    PlanService(OrgService orgs, UserService users, BillingProvider billing, TransactionOperations tx) {
        this.orgs = orgs;
        this.users = users;
        this.billing = billing;
        this.tx = tx;
    }

    /** @return the hosted checkout page; the plan stays as it is until billing confirms */
    public URI checkout(OrgId org, Plan plan, Integer seats) {
        if (plan != Plan.PAID) {
            throw new ValidationException("Invalid checkout", List.of("plan must be PAID"));
        }
        if (seats == null || seats < 1) {
            throw new ValidationException("Invalid checkout", List.of("seats must be at least 1"));
        }
        orgs.get(org);
        try {
            return billing.checkoutUrl(org, plan, seats);
        } catch (RuntimeException e) {
            log.warn("Checkout for org {} failed at the billing provider", org.value(), e);
            throw new BillingUnavailableException("Billing is not available right now. Try again later.", e);
        }
    }

    public URI portal(OrgId org) {
        orgs.get(org);
        try {
            return billing.portalUrl(org);
        } catch (RuntimeException e) {
            log.warn("Billing portal for org {} failed at the billing provider", org.value(), e);
            throw new BillingUnavailableException("Billing is not available right now. Try again later.", e);
        }
    }

    /**
     * Asks the provider to move the organisation to FREE. Allowed only when Admin + Responder seats used (pending
     * invites included) are at most 5 (S11). Upgrading goes through {@link #checkout}, so only FREE is accepted.
     *
     * @throws ConflictException code {@value #DOWNGRADE_SEAT_LIMIT} or {@value #ALREADY_FREE}
     */
    public void requestDowngrade(OrgId org, Plan target) {
        if (target != Plan.FREE) {
            throw new ValidationException("Invalid plan change", List.of("plan must be FREE; upgrade through checkout"));
        }
        tx.executeWithoutResult(status -> {
            var o = orgs.lock(org);
            if (o.plan() == Plan.FREE) {
                throw ConflictException.withCode(ALREADY_FREE, "The organisation is already on the Free plan.");
            }
            int used = users.seats(org).used();
            if (used > SeatPolicy.FREE_LIMIT) {
                throw ConflictException.withCode(DOWNGRADE_SEAT_LIMIT, "Free includes " + SeatPolicy.FREE_LIMIT
                        + " seats and " + used + " are in use. Deactivate users first.");
            }
        });
        // Asked after the decision committed; an outage changes nothing and the admin can retry.
        try {
            billing.requestPlanChange(org, target);
        } catch (RuntimeException e) {
            log.warn("Plan change request for org {} failed at the billing provider", org.value(), e);
            throw new BillingUnavailableException("Billing is not available right now. Try again later.", e);
        }
    }
}
