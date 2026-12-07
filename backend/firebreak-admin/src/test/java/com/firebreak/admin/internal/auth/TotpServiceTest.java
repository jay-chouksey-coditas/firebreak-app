package com.firebreak.admin.internal.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TotpServiceTest {

    // RFC 6238 appendix B secret; the 6-digit code is the last six digits of the published 8-digit value.
    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final Instant T = Instant.ofEpochSecond(59);

    @Test
    void producesTheRfc6238TestVector() {
        assertThat(TotpService.code(SECRET, TotpService.stepOf(T))).isEqualTo("287082");
        assertThat(TotpService.code(SECRET, TotpService.stepOf(Instant.ofEpochSecond(1111111109L)))).isEqualTo("081804");
    }

    @Test
    void acceptsTheCurrentAndAdjacentStepsOnly() {
        long step = TotpService.stepOf(T);
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step), T, null)).hasValue(step);
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step - 1), T, null)).hasValue(step - 1);
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step + 1), T, null)).hasValue(step + 1);
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step - 2), T, null)).isEmpty();
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step + 2), T, null)).isEmpty();
    }

    @Test
    void aCodeCanNeverBeUsedTwice() {
        long step = TotpService.stepOf(T);
        String code = TotpService.code(SECRET, step);
        assertThat(TotpService.matchStep(SECRET, code, T, step)).isEmpty();
        // an earlier step than the last used one is also refused
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step - 1), T, step)).isEmpty();
        assertThat(TotpService.matchStep(SECRET, TotpService.code(SECRET, step + 1), T, step)).hasValue(step + 1);
    }

    @Test
    void rejectsMalformedCodes() {
        assertThat(TotpService.matchStep(SECRET, null, T, null)).isEmpty();
        assertThat(TotpService.matchStep(SECRET, "12345", T, null)).isEmpty();
        assertThat(TotpService.matchStep(SECRET, "abcdef", T, null)).isEmpty();
        assertThat(TotpService.matchStep(SECRET, "2870820", T, null)).isEmpty();
    }

    @Test
    void base32RoundTrips() {
        assertThat(TotpService.fromBase32(TotpService.base32(SECRET))).isEqualTo(SECRET);
        assertThat(TotpService.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
    }
}
