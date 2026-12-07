package com.firebreak;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.app.AppIntegrationTest;
import org.junit.jupiter.api.Test;

/** The assembled app reports healthy, without credentials and without any third-party connector. */
class HealthEndpointTest extends AppIntegrationTest {

    @Test
    void healthEndpointReportsUp() throws Exception {
        Resp response = get("/actuator/health");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }
}
