package com.firebreak.admin.internal.paged;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * Admins hear about a paged person at most once per calendar month (S6, A6). The month is the one the person was
 * paged in, read in the organisation's time zone (G-26), not the server's and not UTC. Pure: no I/O.
 */
public final class AdminNoticePolicy {

    private AdminNoticePolicy() {}

    /** The calendar month of {@code pagedAt} in the organisation's zone. */
    public static YearMonth bucket(Instant pagedAt, ZoneId orgZone) {
        return YearMonth.from(pagedAt.atZone(orgZone));
    }

    /** Only the first grant of a person in a month notifies admins. */
    public static boolean shouldNotify(boolean firstGrantThisMonth) {
        return firstGrantThisMonth;
    }
}
