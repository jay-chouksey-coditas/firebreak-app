package com.firebreak.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.ActiveProfiles;

/** TC-APP-BOOT-004: a region profile overrides configuration without touching code. */
@ActiveProfiles("region-a")
class RegionProfileTest extends AppIntegrationTest {

    @Value("${firebreak.region}")
    String region;

    @Test
    void regionProfileOverridesConfig() {
        assertThat(region).isEqualTo("region-a");
    }
}
