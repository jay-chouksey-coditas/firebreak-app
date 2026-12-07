package com.firebreak.admin.internal.plan;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.internal.org.OrgRepository;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TC-ADM-PLAN-024: plan and purchased seats have exactly one writer (decision A1). */
class PlanWriterArchTest {

    private static final JavaClasses ADMIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.admin");

    @Test
    void onlySubscriptionSyncCallsTheSubscriptionWrite() {
        noClasses().that().doNotHaveFullyQualifiedName(SubscriptionSyncImpl.class.getName())
                .and().doNotHaveFullyQualifiedName(OrgRepository.class.getName())
                .should().callMethod(OrgRepository.class, "updateSubscription", com.firebreak.common.OrgId.class,
                        com.firebreak.admin.api.Plan.class, Integer.class, String.class, java.time.Instant.class)
                .check(ADMIN);
    }

    @Test
    void noSqlOutsideTheRepositoryAssignsPlanOrPurchasedSeats() throws Exception {
        List<String> offenders = new java.util.ArrayList<>();
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            for (var f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = java.nio.file.Files.readString(f);
                boolean writes = src.matches("(?s).*update\\s+organisation\\s+set[^\"]*(plan|purchased_seats)\\s*=.*");
                if (writes && !f.getFileName().toString().equals("OrgRepository.java")) {
                    offenders.add(f.toString());
                }
            }
        }
        assertThat(offenders).isEmpty();
    }

    @Test
    void thePublicApiExposesNoOtherWayToWritePlans() {
        var writers = ADMIN.stream().filter(c -> c.getPackageName().equals("com.firebreak.admin.api") && c.isInterface())
                .flatMap(c -> c.getMethods().stream())
                .filter(m -> m.getName().toLowerCase().contains("plan") || m.getName().toLowerCase().contains("subscription"))
                .map(m -> m.getFullName()).toList();
        assertThat(writers).containsExactly("com.firebreak.admin.api.Entitlements.planOf(com.firebreak.common.OrgId)",
                "com.firebreak.admin.api.SubscriptionSync.applySubscription(com.firebreak.common.OrgId, com.firebreak.admin.api.Plan, java.lang.Integer, java.lang.String, java.time.Instant)");
    }
}
