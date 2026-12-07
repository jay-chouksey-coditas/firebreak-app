package com.firebreak.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** TC-APP-AUTH-043: metrics answer only to the internal network. */
class InternalOnlyFilterTest {

    private final InternalOnlyFilter filter = new InternalOnlyFilter(
            new InternalNetworkMatcher(List.of("127.0.0.0/8", "::1/128", "10.0.0.0/8")),
            new ApiErrorWriter(JsonMapper.builder().build()));

    private int status(String path, String remote) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setRequestURI(path);
        request.setRemoteAddr(remote);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return chain.getRequest() == null ? response.getStatus() : 200;
    }

    @Test
    void metricsAreRefusedFromOutsideAndOpenInside() throws Exception {
        assertThat(status("/actuator/metrics", "203.0.113.5")).isEqualTo(403);
        assertThat(status("/actuator/prometheus", "203.0.113.5")).isEqualTo(403);
        assertThat(status("/actuator/metrics/jvm.memory.used", "203.0.113.5")).isEqualTo(403);
        assertThat(status("/actuator/prometheus", "10.0.0.1")).isEqualTo(200);
        assertThat(status("/actuator/metrics", "127.0.0.1")).isEqualTo(200);
        assertThat(status("/actuator/prometheus", "0:0:0:0:0:0:0:1")).isEqualTo(200);
    }

    @Test
    void otherPathsAreNotAffected() throws Exception {
        assertThat(status("/actuator/health", "203.0.113.5")).isEqualTo(200);
        assertThat(status("/api/v1/services", "203.0.113.5")).isEqualTo(200);
    }

    @Test
    void aForwardedHeaderCannotMakeAnOutsiderInternal() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/prometheus");
        request.setRequestURI("/actuator/prometheus");
        request.setRemoteAddr("203.0.113.5");
        request.addHeader("X-Forwarded-For", "10.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(403);
    }
}
