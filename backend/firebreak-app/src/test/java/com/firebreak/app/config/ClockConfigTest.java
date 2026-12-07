package com.firebreak.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/** TC-APP-CLK-001, CLK-003: one UTC clock, and JSON timestamps end in Z whatever the JVM zone. */
class ClockConfigTest {

    @Test
    void exactlyOneUtcClockBean() {
        new ApplicationContextRunner().withUserConfiguration(ClockConfig.class).run(ctx -> {
            assertThat(ctx.getBeansOfType(Clock.class)).hasSize(1);
            assertThat(ctx.getBean(Clock.class).getZone()).isEqualTo(ZoneOffset.UTC);
        });
    }

    @Test
    void serialisationIsUtcRegardlessOfJvmZone() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
        try {
            new ApplicationContextRunner().withUserConfiguration(ClockConfig.class, FirebreakJsonConfig.class).run(ctx -> {
                JsonMapper mapper = JsonMapper.builder().addModule(ctx.getBean(SimpleModule.class)).build();
                assertThat(mapper.writeValueAsString(Instant.parse("2026-12-04T10:15:30.123Z")))
                        .isEqualTo("\"2026-12-04T10:15:30.123Z\"");
                assertThat(Instant.now(ctx.getBean(Clock.class)).toString()).endsWith("Z");
            });
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
