package com.firebreak.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TC-APP-ERR-021: secrets and personal data never leave in an error message. */
class ApiErrorSanitizerTest {

    @Test
    void masksTokensKeysAndEmails() {
        assertThat(ApiErrorSanitizer.sanitize("bad header Bearer abc.def-ghi")).doesNotContain("abc.def");
        assertThat(ApiErrorSanitizer.sanitize("token sk_live_ABCDEF123456 rejected")).doesNotContain("ABCDEF123456");
        assertThat(ApiErrorSanitizer.sanitize("key fbk_k1234567_" + "a".repeat(40))).doesNotContain("aaaa");
        assertThat(ApiErrorSanitizer.sanitize("hash 0123456789abcdef0123456789abcdef0123")).doesNotContain("0123456789abcdef");
        assertThat(ApiErrorSanitizer.sanitize("user jane.doe@example.com not found")).doesNotContain("jane.doe");
    }

    @Test
    void leavesOrdinaryMessagesAndUuidsAlone() {
        String text = "Service 3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10 not found in this organisation";
        assertThat(ApiErrorSanitizer.sanitize(text)).isEqualTo(text);
        assertThat(ApiErrorSanitizer.sanitize(null)).isNull();
        assertThat(ApiErrorSanitizer.sanitize("Name must be at most 100 characters")).isEqualTo("Name must be at most 100 characters");
    }
}
