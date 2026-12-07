package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SeatLimitKind;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.events.OrgRoleChanged;
import com.firebreak.admin.api.events.SeatThresholdReached;
import com.firebreak.admin.api.events.UserCreated;
import com.firebreak.admin.support.FakeBillingProvider.SeatRequest;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.util.List;
import org.junit.jupiter.api.Test;

class SeatServiceIT extends UserTestBase {

    private static String code(Throwable t) {
        return ((ConflictException) t).code();
    }

    private void assertSeatLimit(Throwable t) {
        assertThat(t).isInstanceOf(ConflictException.class);
        assertThat(code(t)).isEqualTo("SEAT_LIMIT_FREE");
    }

    // ---- counting (SEAT-001/010)

    @Test
    void seatsUsedCountsActiveAndInvitedAdminsAndRespondersOnly() {
        OrgId org = free(2, 1, 3);
        raw(org, OrgRole.RESPONDER, UserStatus.INVITED);
        raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        var s = service.seats(org);
        assertThat(s.used()).isEqualTo(4);
        assertThat(s.byRole()).containsEntry(OrgRole.ADMIN, 2).containsEntry(OrgRole.RESPONDER, 2)
                .containsEntry(OrgRole.VIEWER, 3);
        assertThat(s.plan()).isEqualTo(Plan.FREE);
        assertThat(s.limit()).isEqualTo(5);
        assertThat(s.purchased()).isNull();
    }

    @Test
    void paidSeatsShowThePurchasedQuantityAsTheLimit() {
        OrgId org = org(Plan.PAID, 10, 1, 3, 0);
        var s = service.seats(org);
        assertThat(s.limit()).isEqualTo(10);
        assertThat(s.purchased()).isEqualTo(10);
    }

    // ---- Free limit (SEAT-002/016-022/030/031/039)

    @Test
    void freeInviteReachingExactlyFiveSucceedsAndSignalsTheThreshold() {
        OrgId org = free(1, 3, 0);
        service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, false);
        assertThat(used(org)).isEqualTo(5);
        assertThat(events.of(SeatThresholdReached.class)).singleElement().satisfies(e -> {
            assertThat(e.used()).isEqualTo(5);
            assertThat(e.limit()).isEqualTo(5);
            assertThat(e.kind()).isEqualTo(SeatLimitKind.FREE_LIMIT);
        });
    }

    @Test
    void freeAtFiveBlocksInviteAdminInviteViewerUpgradeAndReactivateWithNoSideEffects() {
        OrgId org = free(1, 4, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        var deactivated = raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        events.clear();
        emails.reset();

        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", "a@acme.io", OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "B", "b@acme.io", OrgRole.ADMIN, false)).satisfies(this::assertSeatLimit);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
        assertThatThrownBy(() -> service.reactivate(org, SYSTEM, deactivated.id(), false)).satisfies(this::assertSeatLimit);

        assertThat(used(org)).isEqualTo(5);
        assertThat(events.all()).isEmpty();
        assertThat(emails.sent).isEmpty();
        assertThat(service.get(org, viewer.id()).role()).isEqualTo(OrgRole.VIEWER);
        assertThat(service.get(org, deactivated.id()).status()).isEqualTo(UserStatus.DEACTIVATED);
        assertThat(jdbc.sql("select count(*) from app_user where email_key in ('a@acme.io','b@acme.io')").query(Long.class).single()).isZero();
    }

    @Test
    void pendingInvitesCountTowardTheLimit() {
        OrgId org = free(1, 3, 0);
        raw(org, OrgRole.RESPONDER, UserStatus.INVITED);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", "a@acme.io", OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
    }

    @Test
    void acknowledgingDoesNotBypassTheFreeLimit() {
        OrgId org = free(1, 4, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, true)).satisfies(this::assertSeatLimit);
        assertThat(billing.seatRequests).isEmpty();
    }

    @Test
    void swappingAdminAndResponderNeverHitsSeatErrors() {
        OrgId org = free(1, 4, 0);
        UserRecord rsp = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        var someResponder = service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0);
        assertThat(service.changeRole(org, SYSTEM, someResponder.id(), OrgRole.ADMIN, false).role()).isEqualTo(OrgRole.ADMIN);
        assertThat(used(org)).isEqualTo(5);
        assertThat(rsp.role()).isEqualTo(OrgRole.VIEWER);
    }

    @Test
    void aFreeOrgAboveTheLimitCanOnlyShrinkOrSwap() {
        OrgId org = free(1, 5, 1); // 6 paid seats after a subscription ended
        UserRecord viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().stream()
                .map(s -> reload2(org, s.id())).findFirst().orElseThrow();
        UserRecord responder = reload2(org, service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0).id());
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
        assertThat(service.changeRole(org, SYSTEM, responder.id(), OrgRole.ADMIN, false).role()).isEqualTo(OrgRole.ADMIN); // swap
        assertThat(used(org)).isEqualTo(6);
        UserRecord another = reload2(org, service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0).id());
        service.changeRole(org, SYSTEM, another.id(), OrgRole.VIEWER, false);
        assertThat(used(org)).isEqualTo(5);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
    }

    private UserRecord reload2(OrgId org, com.firebreak.common.UserId id) {
        return service.get(org, id);
    }

    @Test
    void provisionalUpgradeObeysTheFreeLimit() {
        OrgId org = free(1, 4, 0);
        UserRecord prov = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE, com.firebreak.admin.api.UserSource.PAGED_PROVISIONAL);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, prov.id(), OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
    }

    // ---- role change basics (SEAT-003/004/011/013/028/029/035)

    @Test
    void viewerToResponderTakesASeatAndPublishesTheRoleChange() {
        OrgId org = free(1, 1, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, false);
        assertThat(used(org)).isEqualTo(3);
        assertThat(events.of(OrgRoleChanged.class)).singleElement().satisfies(e -> {
            assertThat(e.oldRole()).isEqualTo(OrgRole.VIEWER);
            assertThat(e.newRole()).isEqualTo(OrgRole.RESPONDER);
            assertThat(e.actor()).isEqualTo(SYSTEM);
        });
        assertThat(events.of(AuditEvent.class)).singleElement()
                .satisfies(a -> assertThat(a.after()).contains("RESPONDER"));
    }

    @Test
    void demotionReleasesTheSeatAtOnceAndKeepsHistory() {
        OrgId org = free(1, 4, 0);
        var rsp = service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0);
        service.changeRole(org, SYSTEM, rsp.id(), OrgRole.VIEWER, false);
        assertThat(used(org)).isEqualTo(4);
        var history = service.seatHistory(rsp.id());
        assertThat(history).hasSize(2);
        assertThat(history.get(0).releasedAt()).isNotNull();
        assertThat(history.get(1).type()).isEqualTo(OrgRole.VIEWER);
        assertThat(history.get(1).releasedAt()).isNull();
    }

    @Test
    void seatTypeAlwaysMatchesTheRoleAfterAnySequenceOfChanges() {
        OrgId org = free(2, 1, 1);
        var target = service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0);
        OrgRole[] steps = {OrgRole.ADMIN, OrgRole.VIEWER, OrgRole.RESPONDER, OrgRole.RESPONDER, OrgRole.ADMIN, OrgRole.VIEWER};
        for (OrgRole r : steps) {
            service.changeRole(org, SYSTEM, target.id(), r, false);
            var open = repo.openSeats(org).stream().filter(s -> s.user().equals(target.id())).toList();
            assertThat(open).hasSize(1);
            assertThat(open.get(0).type()).isEqualTo(r);
        }
        service.deactivate(org, SYSTEM, target.id());
        assertThat(repo.openSeats(org).stream().filter(s -> s.user().equals(target.id()))).isEmpty();
    }

    @Test
    void sameRoleIsANoOpAndUnknownOrDeactivatedIsRejected() {
        OrgId org = free(1, 1, 0);
        var rsp = service.list(org, null, OrgRole.RESPONDER, null, null, null).items().get(0);
        events.clear();
        service.changeRole(org, SYSTEM, rsp.id(), OrgRole.RESPONDER, false);
        assertThat(events.all()).isEmpty();
        UserRecord dct = raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, dct.id(), OrgRole.ADMIN, false)).isInstanceOf(ConflictException.class);
        assertThat(reload(dct).role()).isEqualTo(OrgRole.RESPONDER);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, rsp.id(), null, false)).isInstanceOf(ValidationException.class);
    }

    // ---- last admin (SEAT-012/025/026/027)

    @Test
    void theLastActiveAdminCannotBeDeactivatedOrDemoted() {
        OrgId org = free(1, 1, 0);
        var admin = service.list(org, null, OrgRole.ADMIN, null, null, null).items().get(0);
        events.clear();
        assertThatThrownBy(() -> service.deactivate(org, SYSTEM, admin.id())).satisfies(t -> assertThat(code(t)).isEqualTo("LAST_ADMIN"));
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, admin.id(), OrgRole.RESPONDER, false)).satisfies(t -> assertThat(code(t)).isEqualTo("LAST_ADMIN"));
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, admin.id(), OrgRole.VIEWER, false)).satisfies(t -> assertThat(code(t)).isEqualTo("LAST_ADMIN"));
        assertThat(service.get(org, admin.id()).role()).isEqualTo(OrgRole.ADMIN);
        assertThat(events.all()).isEmpty();
    }

    @Test
    void anInvitedAdminIsNotAnActiveAdmin() {
        OrgId org = free(1, 0, 0);
        raw(org, OrgRole.ADMIN, UserStatus.INVITED);
        var admin = service.list(org, null, OrgRole.ADMIN, UserStatus.ACTIVE, null, null).items().get(0);
        assertThatThrownBy(() -> service.changeRole(org, SYSTEM, admin.id(), OrgRole.RESPONDER, false))
                .satisfies(t -> assertThat(code(t)).isEqualTo("LAST_ADMIN"));
    }

    @Test
    void anAdminMayDemoteThemselvesWhenAnotherActiveAdminExists() {
        OrgId org = free(2, 0, 0);
        var admin = service.list(org, null, OrgRole.ADMIN, null, null, null).items().get(0);
        assertThat(service.changeRole(org, SYSTEM, admin.id(), OrgRole.RESPONDER, false).role()).isEqualTo(OrgRole.RESPONDER);
    }

    // ---- Paid (SEAT-005..009/023/024/034/037)

    @Test
    void paidWithinPurchasedNeedsNoWarningAndNoBillingCall() {
        OrgId org = org(Plan.PAID, 10, 1, 3, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, false);
        assertThat(billing.seatRequests).isEmpty();
    }

    @Test
    void paidBeyondPurchasedWarnsFirstThenAppliesWithAcknowledgementAndAsksBillingOnce() {
        OrgId org = org(Plan.PAID, 3, 1, 2, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        for (boolean ack : new boolean[] {false}) {
            assertThatThrownBy(() -> service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, ack))
                    .satisfies(t -> assertThat(code(t)).isEqualTo("SEAT_WARNING_PURCHASED"));
        }
        assertThat(service.get(org, viewer.id()).role()).isEqualTo(OrgRole.VIEWER);
        assertThat(events.of(OrgRoleChanged.class)).isEmpty();
        assertThat(billing.seatRequests).isEmpty();

        service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, true);
        assertThat(billing.seatRequests).containsExactly(new SeatRequest(org, 4));
        assertThat(jdbc.sql("select purchased_seats from organisation where id = ?").params(org.value()).query(Integer.class).single())
                .isEqualTo(3); // changes only when the provider confirms
    }

    @Test
    void acknowledgedInviteAndReactivateAskBillingForTheNextQuantity() {
        OrgId org = org(Plan.PAID, 3, 1, 2, 0);
        service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, true);
        assertThat(billing.seatRequests).containsExactly(new SeatRequest(org, 4));
        UserRecord dct = raw(org, OrgRole.RESPONDER, UserStatus.DEACTIVATED);
        assertThatThrownBy(() -> service.reactivate(org, SYSTEM, dct.id(), false))
                .satisfies(t -> assertThat(code(t)).isEqualTo("SEAT_WARNING_PURCHASED"));
        service.reactivate(org, SYSTEM, dct.id(), true);
        assertThat(billing.seatRequests).containsExactly(new SeatRequest(org, 4), new SeatRequest(org, 5));
    }

    @Test
    void aBillingFailureNeverBlocksTheChange() {
        OrgId org = org(Plan.PAID, 3, 1, 2, 1);
        var viewer = service.list(org, null, OrgRole.VIEWER, null, null, null).items().get(0);
        billing.failWith(new RuntimeException("provider down"));
        assertThat(service.changeRole(org, SYSTEM, viewer.id(), OrgRole.RESPONDER, true).role()).isEqualTo(OrgRole.RESPONDER);
    }

    @Test
    void reachingThePurchasedLimitSignalsThePurchasedThreshold() {
        OrgId org = org(Plan.PAID, 10, 1, 8, 0);
        service.invite(org, SYSTEM, "Bob", "bob@acme.io", OrgRole.RESPONDER, false);
        assertThat(events.of(SeatThresholdReached.class)).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo(SeatLimitKind.PURCHASED);
            assertThat(e.used()).isEqualTo(10);
            assertThat(e.limit()).isEqualTo(10);
        });
    }

    @Test
    void noThresholdEventIsPublishedForViewersOrBelowTheLimit() {
        OrgId org = free(1, 1, 0);
        service.invite(org, SYSTEM, "V", "v@acme.io", OrgRole.VIEWER, false);
        service.invite(org, SYSTEM, "R", "r@acme.io", OrgRole.RESPONDER, false);
        assertThat(events.of(SeatThresholdReached.class)).isEmpty();
        assertThat(events.of(UserCreated.class)).hasSize(2);
    }

    // ---- seats never revoked (SEAT-036)

    @Test
    void hittingTheLimitNeverRemovesAnyonesRole() {
        OrgId org = free(1, 5, 0);
        assertThatThrownBy(() -> service.invite(org, SYSTEM, "A", "a@acme.io", OrgRole.RESPONDER, false)).satisfies(this::assertSeatLimit);
        List<UserRecord> before = service.list(org, null, OrgRole.RESPONDER, null, null, null).items().stream()
                .map(s -> service.get(org, s.id())).toList();
        assertThat(before).hasSize(5).allMatch(u -> u.status() == UserStatus.ACTIVE);
    }
}
