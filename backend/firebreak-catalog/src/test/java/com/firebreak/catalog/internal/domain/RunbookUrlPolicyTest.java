package com.firebreak.catalog.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** TC-CAT-RUN-020..026, 040..043 (URL policy, NFR-06). */
class RunbookUrlPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "ftp://files/x", "data:text/html,x", "file:///etc/passwd", "mailto:a@b.c",
            "vbscript:x", "JavaScript:x", " javascript:x", "java\tscript:x", "%6Aavascript:x", "/wiki/x", "wiki.example.com/x",
            "//wiki/x", "https://", "", "http://exa mple.com"})
    void rejects(String url) {
        assertThat(RunbookUrlPolicy.problem(url)).isPresent();
    }

    @Test
    void rejectsNull() {
        assertThat(RunbookUrlPolicy.problem(null)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://wiki.example.com/runbooks/x", "http://wiki/b", "HTTPS://WIKI.EXAMPLE.COM/X",
            "https://wiki.example.com:8443/a?b=c#d"})
    void accepts(String url) {
        assertThat(RunbookUrlPolicy.problem(url)).isEmpty();
    }

    @Test
    void lengthLimitIs2048() {
        String base = "https://wiki.example.com/";
        assertThat(RunbookUrlPolicy.problem(base + "a".repeat(2048 - base.length()))).isEmpty();
        assertThat(RunbookUrlPolicy.problem(base + "a".repeat(2049 - base.length()))).isPresent();
    }
}
