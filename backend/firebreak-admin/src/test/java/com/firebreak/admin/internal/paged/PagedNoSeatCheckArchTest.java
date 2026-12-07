package com.firebreak.admin.internal.paged;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.firebreak.admin.api.spi.BillingProvider;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** TC-ADM-PAGE-038: the grant path makes no seat, plan or billing decision (S5, D7). */
class PagedNoSeatCheckArchTest {

    private static final JavaClasses ADMIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.admin");

    @Test
    void pagedParticipationDependsOnNoSeatPlanOrBillingCode() {
        noClasses().that().resideInAPackage("..internal.paged..")
                .should().dependOnClassesThat().resideInAnyPackage("..internal.seat..", "..internal.plan..")
                .orShould().dependOnClassesThat().areAssignableTo(BillingProvider.class)
                .check(ADMIN);
    }

    @Test
    void pagedParticipationCallsNoSeatOrRoleMethodOnUserService() {
        noClasses().that().resideInAPackage("..internal.paged..")
                .should().callMethodWhere(com.tngtech.archunit.base.DescribedPredicate.describe("a seat or role rule of UserService",
                        c -> c.getTarget().getOwner().isEquivalentTo(com.firebreak.admin.internal.user.UserService.class)
                                && !c.getTarget().getName().equals("provisionPaged")))
                .check(ADMIN);
    }
}
