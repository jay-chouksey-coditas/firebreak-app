package com.firebreak.catalog;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.catalog.api.CatalogAdmin;
import com.firebreak.catalog.api.CatalogImport;
import com.firebreak.catalog.api.ResponderSuggestions;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.Actor;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** TC-CAT-ARCH-001/002/004/005/006, SPC-001/002 (module boundaries, event and API shape, no component field). */
class CatalogArchitectureTest {

    private static final JavaClasses CATALOG = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.catalog");

    @Test
    void catalogDependsOnlyOnCommonAndAdminApi() {
        noClasses().that().resideInAPackage("com.firebreak.catalog..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.firebreak.incident..", "com.firebreak.people..", "com.firebreak.context..", "com.firebreak.comms..",
                        "com.firebreak.statuspage..", "com.firebreak.actions..", "com.firebreak.timeline..", "com.firebreak.pir..",
                        "com.firebreak.reporting..", "com.firebreak.integrations..", "com.firebreak.app..",
                        "com.firebreak.admin.internal..")
                .check(CATALOG);
    }

    @Test
    void apiDoesNotUseInternalCodeAndCatalogDoesNotImplementRequestContext() {
        noClasses().that().resideInAPackage("com.firebreak.catalog.api..")
                .should().dependOnClassesThat().resideInAPackage("com.firebreak.catalog.internal..").check(CATALOG);
        classes().that().resideInAPackage("com.firebreak.catalog..").should().notBeAssignableTo(RequestContext.class).check(CATALOG);
    }

    @Test
    void eventsLiveInTheEventsPackageAreDomainEventsAndNotIncidentEvents() {
        classes().that().implement(DomainEvent.class).and().resideInAPackage("com.firebreak.catalog..")
                .should().resideInAPackage("com.firebreak.catalog.api.events").check(CATALOG);
        classes().that().resideInAPackage("com.firebreak.catalog.api.events")
                .and().areNotAnnotatedWith(org.springframework.modulith.NamedInterface.class)
                .and().haveSimpleNameNotEndingWith("package-info")
                .should().implement(DomainEvent.class).check(CATALOG);
        classes().that().resideInAPackage("com.firebreak.catalog.api.events").should().notBeAssignableTo(IncidentEvent.class)
                .check(CATALOG);
    }

    @Test
    void everyApiMethodTakesTheOrgFirstAndWritesTakeTheActor() {
        for (Class<?> api : List.of(ServiceCatalog.class, CatalogAdmin.class, CatalogImport.class, ResponderSuggestions.class)) {
            for (Method m : api.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                assertThat(m.getParameterTypes()).as(m.toString()).isNotEmpty();
                assertThat(m.getParameterTypes()[0]).as(m.toString()).isEqualTo(OrgId.class);
                if (api == CatalogAdmin.class || api == CatalogImport.class) {
                    assertThat(m.getParameterTypes()[1]).as(m.toString()).isEqualTo(Actor.class);
                }
            }
        }
    }

    @Test
    void noRecordOfTheApiOrItsEventsOrBodiesCarriesAStatusPageComponent() {
        List<String> offenders = CATALOG.stream()
                .filter(c -> c.getPackageName().startsWith("com.firebreak.catalog.api")
                        || c.getPackageName().equals("com.firebreak.catalog.internal.web"))
                .flatMap(c -> c.getAllFields().stream())
                .map(f -> f.getOwner().getSimpleName() + "." + f.getName())
                .filter(n -> n.toLowerCase().contains("component") || n.toLowerCase().contains("statuspage"))
                .toList();
        assertThat(offenders).isEmpty();
    }

    @Test
    void readsWorkOffTheRequestThreadWithoutAnyRequestContext() {
        CatalogFixture f = new CatalogFixture();
        var v = f.create("a");
        var found = CompletableFuture.supplyAsync(() -> f.catalog.find(f.orgA, v.id())).join();
        assertThat(found).isPresent();
    }
}
