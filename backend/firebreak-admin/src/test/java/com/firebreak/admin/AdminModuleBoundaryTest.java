package com.firebreak.admin;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.firebreak.common.RequestContext;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Admin depends only on common, and keeps its internals private (TC-ADM-NFR-025, common K2). */
class AdminModuleBoundaryTest {

    private static final JavaClasses ADMIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.admin");

    @Test
    void adminUsesNoOtherFeatureModuleNorApp() {
        noClasses().that().resideInAPackage("com.firebreak.admin..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.firebreak.incident..", "com.firebreak.people..", "com.firebreak.catalog..",
                        "com.firebreak.context..", "com.firebreak.comms..", "com.firebreak.statuspage..",
                        "com.firebreak.actions..", "com.firebreak.timeline..", "com.firebreak.pir..",
                        "com.firebreak.reporting..", "com.firebreak.integrations..", "com.firebreak.app..")
                .check(ADMIN);
    }

    @Test
    void internalCodeIsNotReferencedFromApi() {
        noClasses().that().resideInAPackage("com.firebreak.admin.api..")
                .should().dependOnClassesThat().resideInAPackage("com.firebreak.admin.internal..")
                .check(ADMIN);
    }

    @Test
    void adminDoesNotImplementRequestContext() {
        classes().that().resideInAPackage("com.firebreak.admin..")
                .should().notBeAssignableTo(RequestContext.class)
                .because("RequestContext is implemented in firebreak-app using admin.api (K2)")
                .check(ADMIN);
    }
}
