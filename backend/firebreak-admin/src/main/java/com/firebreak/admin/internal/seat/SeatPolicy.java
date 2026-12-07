package com.firebreak.admin.internal.seat;

import com.firebreak.admin.api.Plan;
import java.util.Objects;

/**
 * Seat decision rules S2-S4, S9 and S11 (specs 3.3). Pure: no I/O, no clock. The caller counts seats and,
 * for paged participation (S5), never calls this at all: seat rules never lock anyone out of an incident (S7).
 */
public final class SeatPolicy {

    public static final int FREE_LIMIT = 5;

    private SeatPolicy() {}

    /**
     * @param purchasedSeats seats bought on Paid (at least 1); ignored on Free
     * @param additionalPaidSeats 0 for a swap between Admin and Responder, 1 for an invite, a Viewer upgraded to a
     *                            paid role, or a reactivation
     */
    public static SeatDecision evaluate(Plan plan, Integer purchasedSeats, SeatCounts current, int additionalPaidSeats) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(current, "current");
        if (additionalPaidSeats < 0) {
            throw new IllegalArgumentException("additionalPaidSeats must not be negative");
        }
        if (additionalPaidSeats == 0) {
            return SeatDecision.ALLOW;
        }
        int wouldUse = current.used() + additionalPaidSeats;
        if (plan == Plan.FREE) {
            return wouldUse > FREE_LIMIT ? SeatDecision.REJECT_FREE_LIMIT : SeatDecision.ALLOW;
        }
        if (purchasedSeats == null || purchasedSeats < 1) {
            throw new IllegalArgumentException("a Paid plan has at least 1 purchased seat");
        }
        return wouldUse > purchasedSeats ? SeatDecision.WARN_PURCHASED : SeatDecision.ALLOW;
    }

    /** S11: Paid to Free is allowed only when Admin + Responder seats used are at most 5. */
    public static boolean canDowngrade(SeatCounts current) {
        return current.used() <= FREE_LIMIT;
    }

    /** S9: an organisation keeps at least one ACTIVE Admin. */
    public static boolean isLastAdmin(long activeAdmins) {
        return activeAdmins <= 1;
    }
}
