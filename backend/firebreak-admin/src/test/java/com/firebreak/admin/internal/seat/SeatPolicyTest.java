package com.firebreak.admin.internal.seat;

import static com.firebreak.admin.internal.seat.SeatDecision.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.internal.seat.SeatCounts.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class SeatPolicyTest {

    private static SeatCounts used(int n) {
        return new SeatCounts(n / 2, n - n / 2);
    }

    @Test
    void freeAtFourPlusOneAllowsAndAtFivePlusOneRejects() {
        assertThat(SeatPolicy.evaluate(Plan.FREE, null, used(4), 1)).isEqualTo(ALLOW);
        assertThat(SeatPolicy.evaluate(Plan.FREE, null, used(5), 1)).isEqualTo(REJECT_FREE_LIMIT);
    }

    @Test
    void swapBetweenAdminAndResponderNeverHitsASeatError() {
        assertThat(SeatPolicy.evaluate(Plan.FREE, null, used(5), 0)).isEqualTo(ALLOW);
        assertThat(SeatPolicy.evaluate(Plan.PAID, 3, used(3), 0)).isEqualTo(ALLOW);
    }

    @Test
    void freeOverTheLimitAfterSubscriptionEndsAllowsSwapsButNotNewSeats() {
        assertThat(SeatPolicy.evaluate(Plan.FREE, null, used(6), 1)).isEqualTo(REJECT_FREE_LIMIT);
        assertThat(SeatPolicy.evaluate(Plan.FREE, null, used(6), 0)).isEqualTo(ALLOW);
    }

    @Test
    void paidAtPurchasedSeatsWarns() {
        assertThat(SeatPolicy.evaluate(Plan.PAID, 3, used(3), 1)).isEqualTo(WARN_PURCHASED);
    }

    @Test
    void paidWithinPurchasedAllows() {
        assertThat(SeatPolicy.evaluate(Plan.PAID, 10, used(4), 1)).isEqualTo(ALLOW);
        assertThat(SeatPolicy.evaluate(Plan.PAID, 10, used(9), 1)).isEqualTo(ALLOW);
        assertThat(SeatPolicy.evaluate(Plan.PAID, 10, used(10), 1)).isEqualTo(WARN_PURCHASED);
    }

    @Test
    void paidWithASingleSeatIsValid() {
        assertThat(SeatPolicy.evaluate(Plan.PAID, 1, used(0), 1)).isEqualTo(ALLOW);
        assertThat(SeatPolicy.evaluate(Plan.PAID, 1, used(1), 1)).isEqualTo(WARN_PURCHASED);
    }

    @Test
    void paidWithoutPurchasedSeatsIsInvalid() {
        assertThatIllegalArgumentException().isThrownBy(() -> SeatPolicy.evaluate(Plan.PAID, null, used(0), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> SeatPolicy.evaluate(Plan.PAID, 0, used(0), 1));
    }

    @Test
    void paidLimitIsNotCappedAtFive() {
        assertThat(SeatPolicy.evaluate(Plan.PAID, 50, used(20), 1)).isEqualTo(ALLOW);
    }

    @Test
    void downgradeOkAtFiveNotAtSix() {
        assertThat(SeatPolicy.canDowngrade(used(5))).isTrue();
        assertThat(SeatPolicy.canDowngrade(used(0))).isTrue();
        assertThat(SeatPolicy.canDowngrade(used(6))).isFalse();
    }

    @Test
    void lastAdmin() {
        assertThat(SeatPolicy.isLastAdmin(1)).isTrue();
        assertThat(SeatPolicy.isLastAdmin(0)).isTrue();
        assertThat(SeatPolicy.isLastAdmin(2)).isFalse();
    }

    @Test
    void negativeAdditionalSeatsAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> SeatPolicy.evaluate(Plan.FREE, null, used(1), -1));
    }

    @Test
    void seatsUsedCountsOnlyActiveAndInvitedPaidRoles() {
        var members = List.of(
                new Member(OrgRole.ADMIN, UserStatus.ACTIVE), new Member(OrgRole.ADMIN, UserStatus.ACTIVE),
                new Member(OrgRole.RESPONDER, UserStatus.ACTIVE), new Member(OrgRole.RESPONDER, UserStatus.INVITED),
                new Member(OrgRole.VIEWER, UserStatus.ACTIVE), new Member(OrgRole.VIEWER, UserStatus.ACTIVE),
                new Member(OrgRole.VIEWER, UserStatus.INVITED), new Member(OrgRole.RESPONDER, UserStatus.DEACTIVATED),
                new Member(OrgRole.ADMIN, UserStatus.ANONYMISED));
        var counts = SeatCounts.of(members);
        assertThat(counts.admins()).isEqualTo(2);
        assertThat(counts.responders()).isEqualTo(2);
        assertThat(counts.used()).isEqualTo(4);
    }

    @Test
    void propertySeatsUsedEqualsPaidRolesThatAreActiveOrInvited() {
        Random random = new Random(42);
        for (int run = 0; run < 200; run++) {
            List<Member> members = new ArrayList<>();
            long expected = 0;
            for (int i = 0; i < random.nextInt(60); i++) {
                OrgRole role = OrgRole.values()[random.nextInt(3)];
                UserStatus status = UserStatus.values()[random.nextInt(4)];
                members.add(new Member(role, status));
                boolean seat = (status == UserStatus.ACTIVE || status == UserStatus.INVITED) && role != OrgRole.VIEWER;
                if (seat) {
                    expected++;
                }
            }
            assertThat(SeatCounts.of(members).used()).isEqualTo((int) expected);
        }
    }

    @Test
    void anActionThatWouldHitALimitNeverShrinksTheCount() {
        // S7: a limit only blocks adding seats; whatever the decision, "additional 0" is always allowed
        for (Plan plan : Plan.values()) {
            for (int used = 0; used < 30; used++) {
                assertThat(SeatPolicy.evaluate(plan, plan == Plan.PAID ? 1 : null, used(used), 0)).isEqualTo(ALLOW);
            }
        }
    }
}
