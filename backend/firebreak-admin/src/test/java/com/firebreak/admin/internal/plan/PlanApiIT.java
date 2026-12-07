package com.firebreak.admin.internal.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SubscriptionSync;
import com.firebreak.admin.api.events.PlanChanged;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.admin.support.FakeBillingProvider;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class PlanApiIT extends ApiIT {

    private static final Instant T1 = Instant.parse("2026-12-03T10:00:00Z");

    @Autowired SubscriptionSync sync;

    private void paid(UserRecord admin, int seats) {
        sync.applySubscription(admin.orgId(), Plan.PAID, seats, "sub_1", T1);
    }

    private String plan(UserRecord admin) {
        return jdbc.sql("select plan from organisation where id = ?").params(admin.orgId().value()).query(String.class).single();
    }

    @Test
    void checkoutReturnsTheProviderUrlAndChangesNothing() throws Exception {
        UserRecord admin = signUpAdmin();
        events.clear();
        call(HttpMethod.POST, "/api/v1/org/billing/checkout", sessionOf(admin), "{\"plan\":\"PAID\",\"seats\":6}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.url").value("https://billing.test/checkout?plan=PAID&seats=6"));
        call(HttpMethod.POST, "/api/v1/org/billing/checkout", sessionOf(admin), "{\"plan\":\"PAID\",\"seats\":1}").andExpect(status().isOk());
        assertThat(plan(admin)).isEqualTo("FREE");
        assertThat(events.of(PlanChanged.class)).isEmpty();
    }

    @Test
    void checkoutRejectsBadSeatsAndPlansWithoutCallingTheProvider() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        billing.failWith(new IllegalStateException("must not be called"));
        for (String body : new String[] {"{\"plan\":\"PAID\",\"seats\":0}", "{\"plan\":\"PAID\",\"seats\":-1}", "{\"plan\":\"PAID\"}",
                "{\"plan\":\"FREE\",\"seats\":1}", "{\"seats\":2}", "{\"plan\":\"GOLD\",\"seats\":2}", "{\"plan\":\"PAID\",\"seats\":1,\"x\":1}"}) {
            call(HttpMethod.POST, "/api/v1/org/billing/checkout", token, body).andExpect(status().isBadRequest());
        }
    }

    @Test
    void portalReturnsTheProviderUrl() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        call(HttpMethod.GET, "/api/v1/org/billing/portal", sessionOf(admin), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("https://billing.test/portal"));
    }

    @Test
    void aProviderOutageIs503AndNeverChangesThePlan() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        String token = sessionOf(admin);
        billing.failWith(new IllegalStateException("provider down"));
        call(HttpMethod.POST, "/api/v1/org/billing/checkout", token, "{\"plan\":\"PAID\",\"seats\":3}")
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("BILLING_UNAVAILABLE"));
        call(HttpMethod.GET, "/api/v1/org/billing/portal", token, null).andExpect(status().isServiceUnavailable());
        call(HttpMethod.PUT, "/api/v1/org/plan", token, "{\"plan\":\"FREE\"}").andExpect(status().isServiceUnavailable());
        assertThat(plan(admin)).isEqualTo("PAID");
        call(HttpMethod.GET, "/api/v1/org/entitlements", token, null).andExpect(jsonPath("$.plan").value("PAID"));
    }

    @Test
    void downgradeWithFiveSeatsIsAcceptedAsksTheProviderOnceAndStaysPaidUntilConfirmed() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        for (int i = 0; i < 4; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        events.clear();
        call(HttpMethod.PUT, "/api/v1/org/plan", sessionOf(admin), "{\"plan\":\"FREE\"}").andExpect(status().isAccepted());
        assertThat(billing.planRequests).containsExactly(new FakeBillingProvider.PlanRequest(admin.orgId(), Plan.FREE));
        assertThat(plan(admin)).isEqualTo("PAID");
        assertThat(events.of(PlanChanged.class)).isEmpty();

        sync.applySubscription(admin.orgId(), Plan.FREE, null, "sub_1", T1.plusSeconds(1));
        assertThat(plan(admin)).isEqualTo("FREE");
    }

    @Test
    void downgradeWithSixSeatsIs409AndNothingIsRequested() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        for (int i = 0; i < 5; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        call(HttpMethod.PUT, "/api/v1/org/plan", sessionOf(admin), "{\"plan\":\"FREE\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOWNGRADE_SEAT_LIMIT"));
        assertThat(billing.planRequests).isEmpty();
        assertThat(plan(admin)).isEqualTo("PAID");
    }

    @Test
    void aPendingInviteCountsTowardsTheDowngradeLimit() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        for (int i = 0; i < 4; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        users.invite(admin.orgId(), new com.firebreak.common.Actor.UserActor(admin.id()), "Pending", uniqueEmail("pending"),
                OrgRole.RESPONDER, false);
        call(HttpMethod.PUT, "/api/v1/org/plan", sessionOf(admin), "{\"plan\":\"FREE\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOWNGRADE_SEAT_LIMIT"));
    }

    @Test
    void viewersDoNotCountTowardsTheDowngradeLimit() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        for (int i = 0; i < 8; i++) {
            activeUser(admin, OrgRole.VIEWER);
        }
        call(HttpMethod.PUT, "/api/v1/org/plan", sessionOf(admin), "{\"plan\":\"FREE\"}").andExpect(status().isAccepted());
    }

    @Test
    void paidCannotBeSetByPutAndFreeOnFreeIsRefused() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        call(HttpMethod.PUT, "/api/v1/org/plan", token, "{\"plan\":\"PAID\"}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/api/v1/org/plan", token, "{}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/api/v1/org/plan", token, "{\"plan\":\"FREE\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_FREE"));
        assertThat(billing.planRequests).isEmpty();
    }

    @Test
    void onlyAdminsMayUseTheBillingEndpoints() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 10);
        for (OrgRole role : new OrgRole[] {OrgRole.RESPONDER, OrgRole.VIEWER}) {
            String token = sessionOf(activeUser(admin, role));
            call(HttpMethod.POST, "/api/v1/org/billing/checkout", token, "{\"plan\":\"PAID\",\"seats\":2}").andExpect(status().isForbidden());
            call(HttpMethod.GET, "/api/v1/org/billing/portal", token, null).andExpect(status().isForbidden());
            call(HttpMethod.PUT, "/api/v1/org/plan", token, "{\"plan\":\"FREE\"}").andExpect(status().isForbidden());
        }
        assertThat(billing.planRequests).isEmpty();
    }

    @Test
    void thereIsNoWebhookOrOtherPlanWritePathInAdmin() {
        var mapping = wac.getBean(org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        var plansWritten = mapping.getHandlerMethods().keySet().stream()
                .flatMap(i -> i.getPathPatternsCondition().getPatternValues().stream())
                .filter(p -> p.contains("webhook") || p.contains("subscription")).toList();
        assertThat(plansWritten).isEmpty();
    }

    @Test
    void paidWithOneSeatShowsOnTheSeatsPage() throws Exception {
        UserRecord admin = signUpAdmin();
        paid(admin, 1);
        call(HttpMethod.GET, "/api/v1/seats", sessionOf(admin), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("PAID")).andExpect(jsonPath("$.purchased").value(1));
    }
}
