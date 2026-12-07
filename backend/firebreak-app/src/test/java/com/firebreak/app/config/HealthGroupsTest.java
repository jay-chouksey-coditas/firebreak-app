package com.firebreak.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.app.AppIntegrationTest;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** TC-APP-HLT-001..004, 011, 012, 020, 021 and BOOT-003, 020: connectors never turn the app's own health DOWN. */
@Import(HealthGroupsTest.Connectors.class)
class HealthGroupsTest extends AppIntegrationTest {

    static final AtomicBoolean SLACK_UP = new AtomicBoolean(true);
    static final AtomicBoolean PAGERDUTY_UP = new AtomicBoolean(true);

    static class Stub extends AbstractHealthIndicator {
        private final AtomicBoolean up;

        Stub(AtomicBoolean up) {
            this.up = up;
        }

        @Override
        protected void doHealthCheck(Health.Builder builder) {
            if (up.get()) {
                builder.up();
            } else {
                builder.down();
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Connectors {
        @Bean("connector-slackHealthIndicator")
        Stub slack() {
            return new Stub(SLACK_UP);
        }

        @Bean("connector-pagerdutyHealthIndicator")
        Stub pagerduty() {
            return new Stub(PAGERDUTY_UP);
        }
    }

    @BeforeEach
    void connectorsUp() {
        SLACK_UP.set(true);
        PAGERDUTY_UP.set(true);
    }

    private String status(String path) throws Exception {
        Resp r = get(path);
        var node = r.json(mapper).get("status");
        assertThat(node).as(path + " -> " + r.status() + " " + r.body()).isNotNull();
        return node.asString();
    }

    @Test
    void livenessAndReadinessAreUp() throws Exception {
        assertThat(get("/actuator/health/liveness").status()).isEqualTo(200);
        assertThat(status("/actuator/health/liveness")).isEqualTo("UP");
        assertThat(get("/actuator/health/readiness").status()).isEqualTo(200);
        assertThat(status("/actuator/health/readiness")).isEqualTo("UP");
        assertThat(status("/actuator/health/connectors")).isEqualTo("UP");
    }

    @Test
    void aggregateStaysUpWithAllConnectorsDown() throws Exception {
        SLACK_UP.set(false);
        PAGERDUTY_UP.set(false);

        assertThat(get("/actuator/health").status()).isEqualTo(200);
        assertThat(status("/actuator/health")).isEqualTo("UP");
        assertThat(get("/actuator/health/readiness").status()).isEqualTo(200);
        assertThat(get("/actuator/health/liveness").status()).isEqualTo(200);
        Resp connectors = get("/actuator/health/connectors");
        assertThat(connectors.json(mapper).get("status").asString()).isEqualTo("DOWN");
    }

    @Test
    void connectorFlappingChangesOnlyItsGroup() throws Exception {
        for (int i = 0; i < 3; i++) {
            SLACK_UP.set(false);
            assertThat(status("/actuator/health")).isEqualTo("UP");
            assertThat(status("/actuator/health/connectors")).isEqualTo("DOWN");
            SLACK_UP.set(true);
            assertThat(status("/actuator/health")).isEqualTo("UP");
            assertThat(status("/actuator/health/connectors")).isEqualTo("UP");
        }
    }

    @Test
    void healthExposesNoDetailsAnonymously() throws Exception {
        for (String path : new String[] {"/actuator/health", "/actuator/health/readiness", "/actuator/health/connectors"}) {
            String body = get(path).body();
            assertThat(body).doesNotContain("components", "details", "jdbc", "h2", "slack", "database");
        }
    }

    @Test
    void otherActuatorEndpointsAreClosed() throws Exception {
        for (String path : new String[] {"/actuator/env", "/actuator/beans", "/actuator/heapdump", "/actuator/loggers"}) {
            assertThat(get(path).status()).as(path).isEqualTo(404);
        }
    }

    @Test
    void prometheusServesTextFormat() throws Exception {
        get("/actuator/health"); // make sure there is at least one http request metric
        Resp r = get("/actuator/prometheus");

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.header("Content-Type")).startsWith("text/plain");
        assertThat(r.body()).contains("jvm_memory_used_bytes").contains("http_server_requests");
        assertThat(get("/actuator/metrics").status()).isEqualTo(200);
    }

    @Test
    void monitoringDoesNotNeedPagingOrConnectorBeans() throws Exception {
        // NFR-12: health and metrics answer with no integrations/paging beans doing any work.
        assertThat(get("/actuator/health").status()).isEqualTo(200);
        assertThat(get("/actuator/prometheus").status()).isEqualTo(200);
    }
}
