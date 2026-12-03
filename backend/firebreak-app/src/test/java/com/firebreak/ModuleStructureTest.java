package com.firebreak;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Guards the module layout: every product area is its own module, no module reaches into
 * another module's private code, and modules do not depend on each other in a cycle.
 */
class ModuleStructureTest {

    private static final List<String> AREAS = List.of(
            "incident", "people", "catalog", "context", "comms", "statuspage",
            "actions", "timeline", "pir", "reporting", "admin", "integrations");

    private static final ApplicationModules MODULES = ApplicationModules.of(FirebreakApplication.class);

    @Test
    void modulesRespectBoundaries() {
        MODULES.verify();
    }

    @Test
    void everyProductAreaIsAModule() {
        assertThat(MODULES.stream().map(module -> module.getBasePackage().getName()))
                .containsAll(AREAS.stream().map(area -> "com.firebreak." + area).toList());
    }

    /**
     * Spring Modulith treats a module's root package as public. Firebreak's rule is that only
     * {@code api} is public, so the root package of each area may hold nothing but package-info.
     */
    @Test
    void areaRootPackagesHoldNoTypes() {
        JavaClasses imported = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.firebreak");

        String[] rootPackages = AREAS.stream().map(area -> "com.firebreak." + area).toArray(String[]::new);

        classes().that().resideInAnyPackage(rootPackages)
                .should().haveSimpleName("package-info")
                .because("public types go in the module's api package and private ones in internal")
                .allowEmptyShould(true)
                .check(imported);
    }
}
