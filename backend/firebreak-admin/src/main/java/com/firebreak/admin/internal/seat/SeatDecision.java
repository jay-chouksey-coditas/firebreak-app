package com.firebreak.admin.internal.seat;

/** Outcome of checking an admin action against the seat limits. */
public enum SeatDecision {
    /** Apply the action. */
    ALLOW,
    /** Free plan limit reached: do not apply (409 SEAT_LIMIT_FREE). */
    REJECT_FREE_LIMIT,
    /** Paid plan would exceed purchased seats: ask for acknowledgement (409 SEAT_WARNING_PURCHASED). */
    WARN_PURCHASED
}
