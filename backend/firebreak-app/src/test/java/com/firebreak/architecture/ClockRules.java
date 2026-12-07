package com.firebreak.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;

/** Time comes from an injected {@link Clock}; only {@code ClockConfig} may build a system clock. */
final class ClockRules {

    private ClockRules() {}

    static ArchRule noWallClockShortcuts(String root) {
        return noClasses().that().doNotHaveFullyQualifiedName(root + ".app.config.ClockConfig")
                .should().callMethod(Instant.class, "now")
                .orShould().callMethod(LocalDateTime.class, "now")
                .orShould().callMethod(OffsetDateTime.class, "now")
                .orShould().callMethod(ZonedDateTime.class, "now")
                .orShould().callMethod(LocalDate.class, "now")
                .orShould().callMethod(System.class, "currentTimeMillis")
                .orShould().callMethod(Clock.class, "systemUTC")
                .orShould().callMethod(Clock.class, "systemDefaultZone")
                .because("modules inject java.time.Clock; only ClockConfig builds one (specs 2)")
                .allowEmptyShould(true);
    }
}
