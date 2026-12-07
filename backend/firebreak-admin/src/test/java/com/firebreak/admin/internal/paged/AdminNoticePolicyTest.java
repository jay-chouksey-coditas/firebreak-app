package com.firebreak.admin.internal.paged;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class AdminNoticePolicyTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final ZoneId UTC = ZoneId.of("UTC");

    @Test
    void onlyTheFirstGrantOfTheMonthNotifies() {
        assertThat(AdminNoticePolicy.shouldNotify(true)).isTrue();
        assertThat(AdminNoticePolicy.shouldNotify(false)).isFalse();
    }

    @Test
    void theMonthIsReadInTheOrganisationZone() { // PAGE-025
        Instant lateNovemberUtc = Instant.parse("2026-11-30T19:00:00Z"); // 1 Dec 00:30 in IST
        assertThat(AdminNoticePolicy.bucket(lateNovemberUtc, IST)).isEqualTo(YearMonth.of(2026, 12));
        assertThat(AdminNoticePolicy.bucket(lateNovemberUtc, UTC)).isEqualTo(YearMonth.of(2026, 11));
    }

    @Test
    void differentUtcMonthsCanShareAnOrganisationMonth() { // PAGE-026
        var a = AdminNoticePolicy.bucket(Instant.parse("2026-11-30T19:00:00Z"), IST);
        var b = AdminNoticePolicy.bucket(Instant.parse("2026-12-01T10:00:00Z"), IST);
        assertThat(a).isEqualTo(b);
    }

    @Test
    void theMonthComesFromWhenThePersonWasPagedNotFromTheClock() { // PAGE-029
        Instant pagedAt = Instant.parse("2026-11-30T12:00:00Z");
        assertThat(AdminNoticePolicy.bucket(pagedAt, UTC)).isEqualTo(YearMonth.of(2026, 11));
    }

    @Test
    void theLastInstantOfAMonthBelongsToThatMonth() {
        assertThat(AdminNoticePolicy.bucket(Instant.parse("2026-11-30T23:59:59Z"), UTC)).isEqualTo(YearMonth.of(2026, 11));
        assertThat(AdminNoticePolicy.bucket(Instant.parse("2026-12-01T00:00:00Z"), UTC)).isEqualTo(YearMonth.of(2026, 12));
    }
}
