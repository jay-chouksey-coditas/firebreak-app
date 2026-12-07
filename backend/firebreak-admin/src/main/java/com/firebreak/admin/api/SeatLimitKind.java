package com.firebreak.admin.api;

/** Which seat limit was reached. */
public enum SeatLimitKind {
    /** The Free plan's 5 paid seats. */
    FREE_LIMIT,
    /** The seats bought on the Paid plan. */
    PURCHASED
}
