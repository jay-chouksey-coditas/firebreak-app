package com.firebreak.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.RequestContext;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The architecture rules of firebreak-app (APP-T01): TC-APP-ARCH-002, 003, 014, 020, 021; CLK-002; FAN-003; CTX-011.
 *
 * <p>The module dependency matrix ({@link DependencyMatrixTest}), event rules and wall-clock rule
 * ({@link ConventionRulesTest}) and the kernel rules ({@link KernelRulesTest}) were built with common and are the same
 * rules, not copies; this class adds what only app owns and proves the whole set on the real code. Each rule has a
 * fixture that breaks it, so a rule that stops biting fails its own test.
 *
 * <p>TC-APP-ARCH-020: these tests read every module's classes from the classpath, so they only see the whole system when
 * the full tree is built. A {@code -pl firebreak-app} build against already-installed jars still sees them; CI runs the
 * whole {@code mvnw verify} regardless.
 */
class ArchitectureRulesTest {

    private static final JavaClasses MAIN = ArchSupport.mainClasses();
    private static final String FIX_ROOT = ArchSupport.FIXTURES + ".app";
    private static final JavaClasses FIXTURES = ArchSupport.fixtures("app");

    private static void bites(ArchRule rule, String offender) {
        assertThatThrownBy(() -> rule.check(FIXTURES)).isInstanceOf(AssertionError.class).hasMessageContaining(offender);
    }

    @Test
    void allModulesFollowTheDependencyMatrixAndOnlyUseApiPackages() {
        DependencyMatrix.bytecodeMatchesMatrix(ArchSupport.ROOT, DependencyMatrix.ALLOWED_DEPS).check(MAIN);
        DependencyMatrix.onlyApiPackagesAcrossModules(ArchSupport.ROOT).check(MAIN);
    }

    @Test
    void eventsFollowTheEventRulesAndNothingReadsTheWallClock() {
        for (ArchRule rule : EventRules.all(ArchSupport.ROOT)) {
            rule.check(MAIN);
        }
        ClockRules.noWallClockShortcuts(ArchSupport.ROOT).check(MAIN);
    }

    @Test
    void realCodeSatisfiesEveryAppRule() {
        for (ArchRule rule : AppRules.all(ArchSupport.ROOT)) {
            rule.check(MAIN);
        }
    }

    @Test
    void thereIsExactlyOneRequestContextImplementationAndItIsInApp() {
        List<String> implementors = MAIN.stream()
                .filter(c -> c.isAssignableTo(RequestContext.class) && !c.isInterface())
                .map(c -> c.getName()).toList();

        assertThat(implementors).containsExactly("com.firebreak.app.security.SecurityRequestContext");
    }

    @Test
    void productControllerInAppFails() {
        bites(AppRules.appHoldsNoProductControllers(FIX_ROOT), "ProductController");
        bites(AppRules.appHoldsNoProductControllers(FIX_ROOT), "ProductRestController");
    }

    @Test
    void aModuleDependingOnAppFails() {
        bites(AppRules.nothingDependsOnApp(FIX_ROOT), "UsesApp");
    }

    @Test
    void aModuleUsingSseFails() {
        bites(AppRules.onlyAppStreamsSse(FIX_ROOT), "OwnSse");
    }

    @Test
    void aSecondRequestContextImplementationFails() {
        bites(AppRules.singleRequestContextImplementation(FIX_ROOT), "more than one RequestContext implementation");
    }
}
