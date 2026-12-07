package com.firebreak.admin.internal.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SubscriptionSync;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PlanServiceIT extends ApiIT {

    @Autowired PlanService plans;
    @Autowired SubscriptionSync sync;

    @Test
    void checkoutAsksTheProviderForTheChosenSeatsAndLeavesThePlan() {
        UserRecord admin = signUpAdmin();
        assertThat(plans.checkout(admin.orgId(), Plan.PAID, 6).toString()).isEqualTo("https://billing.test/checkout?plan=PAID&seats=6");
        assertThat(plans.portal(admin.orgId()).toString()).isEqualTo("https://billing.test/portal");
        assertThat(jdbc.sql("select plan from organisation where id = ?").params(admin.orgId().value()).query(String.class).single())
                .isEqualTo("FREE");
    }

    @Test
    void checkoutValidatesBeforeCallingTheProvider() {
        UserRecord admin = signUpAdmin();
        billing.failWith(new IllegalStateException("must not be called"));
        assertThatThrownBy(() -> plans.checkout(admin.orgId(), Plan.PAID, 0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> plans.checkout(admin.orgId(), Plan.PAID, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> plans.checkout(admin.orgId(), Plan.FREE, 3)).isInstanceOf(ValidationException.class);
    }

    @Test
    void aProviderFailureBecomesBillingUnavailable() {
        UserRecord admin = signUpAdmin();
        billing.failWith(new IllegalStateException("down"));
        assertThatThrownBy(() -> plans.checkout(admin.orgId(), Plan.PAID, 2)).isInstanceOf(BillingUnavailableException.class);
        assertThatThrownBy(() -> plans.portal(admin.orgId())).isInstanceOf(BillingUnavailableException.class);
    }

    @Test
    void downgradeIsRefusedAboveFiveSeatsAndAllowedAtFive() {
        UserRecord admin = signUpAdmin();
        sync.applySubscription(admin.orgId(), Plan.PAID, 10, "sub_1", clock.instant());
        for (int i = 0; i < 4; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        plans.requestDowngrade(admin.orgId(), Plan.FREE);
        assertThat(billing.planRequests).hasSize(1);

        activeUser(admin, OrgRole.RESPONDER);
        assertThatThrownBy(() -> plans.requestDowngrade(admin.orgId(), Plan.FREE))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("DOWNGRADE_SEAT_LIMIT"));
        assertThat(billing.planRequests).hasSize(1);
    }
}
