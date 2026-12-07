package com.firebreak.admin.internal.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.Entitlements;
import com.firebreak.admin.api.Feature;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SubscriptionSync;
import com.firebreak.admin.api.events.PlanChanged;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SubscriptionSyncIT extends ApiIT {

    private static final Instant T1 = Instant.parse("2026-12-03T10:00:00Z");

    @Autowired SubscriptionSync sync;
    @Autowired Entitlements entitlements;

    private String stored(OrgId org, String column) {
        return jdbc.sql("select " + column + " from organisation where id = ?").params(org.value()).query(String.class).single();
    }

    @Test
    void confirmationUpgradesStoresTheRefAndPublishesOnce() {
        OrgId org = signUpAdmin().orgId();
        events.clear();
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1);

        assertThat(stored(org, "plan")).isEqualTo("PAID");
        assertThat(stored(org, "purchased_seats")).isEqualTo("10");
        assertThat(stored(org, "subscription_ref")).isEqualTo("sub_1");
        var changed = events.of(PlanChanged.class);
        assertThat(changed).hasSize(1);
        assertThat(changed.get(0).oldPlan()).isEqualTo(Plan.FREE);
        assertThat(changed.get(0).newPlan()).isEqualTo(Plan.PAID);
        assertThat(changed.get(0).purchasedSeats()).isEqualTo(10);
        assertThat(events.of(AuditEvent.class)).anyMatch(a -> a.entityType().equals("Subscription"));
    }

    @Test
    void repeatingTheSameUpdateChangesAndPublishesNothing() {
        OrgId org = signUpAdmin().orgId();
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1);
        events.clear();
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1);
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1.plusSeconds(5));
        assertThat(events.of(PlanChanged.class)).isEmpty();
        assertThat(events.of(AuditEvent.class)).isEmpty();
    }

    @Test
    void aSeatCountChangeAloneIsPublished() {
        OrgId org = signUpAdmin().orgId();
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1);
        events.clear();
        sync.applySubscription(org, Plan.PAID, 12, "sub_1", T1.plusSeconds(1));
        var changed = events.of(PlanChanged.class);
        assertThat(changed).hasSize(1);
        assertThat(changed.get(0).oldPlan()).isEqualTo(Plan.PAID);
        assertThat(changed.get(0).newPlan()).isEqualTo(Plan.PAID);
        assertThat(changed.get(0).purchasedSeats()).isEqualTo(12);
    }

    @Test
    void anOlderUpdateIsIgnored() {
        OrgId org = signUpAdmin().orgId();
        sync.applySubscription(org, Plan.PAID, 10, "sub_1", T1);
        sync.applySubscription(org, Plan.PAID, 12, "sub_1", T1.plusSeconds(60));
        events.clear();
        sync.applySubscription(org, Plan.PAID, 11, "sub_1", T1.plusSeconds(30));
        assertThat(stored(org, "purchased_seats")).isEqualTo("12");
        assertThat(events.of(PlanChanged.class)).isEmpty();
    }

    @Test
    void aPaidPlanNeedsAtLeastOneSeatAndNothingChangesOtherwise() {
        OrgId org = signUpAdmin().orgId();
        events.clear();
        assertThatThrownBy(() -> sync.applySubscription(org, Plan.PAID, null, "s", T1)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> sync.applySubscription(org, Plan.PAID, 0, "s", T1)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> sync.applySubscription(org, null, 1, "s", T1)).isInstanceOf(ValidationException.class);
        assertThat(stored(org, "plan")).isEqualTo("FREE");
        assertThat(events.of(PlanChanged.class)).isEmpty();
    }

    @Test
    void freeStoresNoSeatCountEvenIfOneIsGiven() {
        OrgId org = signUpAdmin().orgId();
        sync.applySubscription(org, Plan.PAID, 6, "sub_1", T1);
        sync.applySubscription(org, Plan.FREE, 6, "sub_1", T1.plusSeconds(1));
        assertThat(jdbc.sql("select purchased_seats from organisation where id = ?").params(org.value())
                .query(Integer.class).optional()).isEmpty();
        assertThat(stored(org, "plan")).isEqualTo("FREE");
    }

    @Test
    void anUnknownOrganisationIsRejected() {
        assertThatThrownBy(() -> sync.applySubscription(new OrgId(UUID.randomUUID()), Plan.PAID, 1, "s", T1))
                .isInstanceOf(com.firebreak.common.NotFoundException.class);
    }

    @Test
    void entitlementsFollowThePlanAndTheCacheIsClearedByPlanChanged() {
        OrgId org = signUpAdmin().orgId();
        assertThat(entitlements.planOf(org)).isEqualTo(Plan.FREE); // now cached
        assertThat(entitlements.has(org, Feature.SSO_SCIM)).isFalse();
        assertThatThrownBy(() -> entitlements.require(org, Feature.SSO_SCIM))
                .isInstanceOfSatisfying(ForbiddenException.class, e -> assertThat(e.code()).isEqualTo("PLAN_REQUIRED"));

        sync.applySubscription(org, Plan.PAID, 6, "sub_1", T1);
        assertThat(entitlements.has(org, Feature.SSO_SCIM)).isTrue(); // at once, not after the time limit
        entitlements.require(org, Feature.SSO_SCIM);
        assertThat(entitlements.maxStatusPages(org)).isEqualTo(1);

        sync.applySubscription(org, Plan.FREE, null, "sub_1", T1.plusSeconds(1));
        assertThat(entitlements.has(org, Feature.SSO_SCIM)).isFalse();
        sync.applySubscription(org, Plan.PAID, 6, "sub_2", T1.plusSeconds(2));
        assertThat(entitlements.has(org, Feature.SSO_SCIM)).isTrue();
    }

    @Test
    void anotherNodeSeesAChangeAfterTheCacheTimeLimit() {
        OrgId org = signUpAdmin().orgId();
        assertThat(entitlements.planOf(org)).isEqualTo(Plan.FREE);
        // A write that bypasses this node (as another node would) is seen once the entry expires.
        jdbc.sql("update organisation set plan = 'PAID', purchased_seats = 3 where id = ?").params(org.value()).update();
        assertThat(entitlements.planOf(org)).isEqualTo(Plan.FREE);
        clock.advance(Duration.ofSeconds(6));
        assertThat(entitlements.planOf(org)).isEqualTo(Plan.PAID);
    }

    @Test
    void endingTheSubscriptionNeverDemotesAnyoneAndTheNextSeatActionIsRefused() {
        UserRecord admin = signUpAdmin();
        sync.applySubscription(admin.orgId(), Plan.PAID, 10, "sub_1", T1);
        for (int i = 0; i < 5; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(6);

        sync.applySubscription(admin.orgId(), Plan.FREE, null, "sub_1", T1.plusSeconds(1));
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(6);
        assertThat(jdbc.sql("select count(*) from app_user where org_id = ? and org_role = 'RESPONDER' and status = 'ACTIVE'")
                .params(admin.orgId().value()).query(Integer.class).single()).isEqualTo(5);
        assertThatThrownBy(() -> activeUserViaService(admin))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("SEAT_LIMIT_FREE"));
    }

    @Test
    void aProviderCutBelowUsageKeepsUsersAndWarnsTheNextInvite() {
        UserRecord admin = signUpAdmin();
        sync.applySubscription(admin.orgId(), Plan.PAID, 10, "sub_1", T1);
        for (int i = 0; i < 7; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        sync.applySubscription(admin.orgId(), Plan.PAID, 5, "sub_1", T1.plusSeconds(1));
        assertThat(stored(admin.orgId(), "purchased_seats")).isEqualTo("5");
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(8);
        assertThatThrownBy(() -> activeUserViaService(admin))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("SEAT_WARNING_PURCHASED"));
    }

    @Test
    void storedAuditRetentionIsKeptButCappedAt365WhileFree() {
        UserRecord admin = signUpAdmin();
        sync.applySubscription(admin.orgId(), Plan.PAID, 6, "sub_1", T1);
        jdbc.sql("update organisation set audit_retention_days = 730 where id = ?").params(admin.orgId().value()).update();
        sync.applySubscription(admin.orgId(), Plan.FREE, null, "sub_1", T1.plusSeconds(1));
        assertThat(stored(admin.orgId(), "audit_retention_days")).isEqualTo("730");
        var org = wac.getBean(com.firebreak.admin.internal.org.OrgService.class).get(admin.orgId());
        assertThat(org.effectiveRetention().auditRetentionDays()).isEqualTo(365);
    }

    private void activeUserViaService(UserRecord admin) {
        users.invite(admin.orgId(), new com.firebreak.common.Actor.UserActor(admin.id()), "Over", uniqueEmail("over"),
                OrgRole.RESPONDER, false);
    }
}
