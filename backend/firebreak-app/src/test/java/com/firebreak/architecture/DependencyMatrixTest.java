package com.firebreak.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Module dependencies stay inside the table in specs 3.2, in the POMs and in the bytecode. */
class DependencyMatrixTest {

    private static final JavaClasses MAIN = ArchSupport.mainClasses();
    private static final String MATRIX_ROOT = ArchSupport.FIXTURES + ".matrix";
    private static final JavaClasses FIXTURES = ArchSupport.fixtures("matrix");

    private static void failsOn(ArchRule rule, String fragment) {
        assertThatThrownBy(() -> rule.check(FIXTURES)).isInstanceOf(AssertionError.class).hasMessageContaining(fragment);
    }

    @Test
    void matrixRowsMatchTheSpec() {
        var m = DependencyMatrix.ALLOWED_DEPS;
        assertThat(m.get("common")).isEmpty();
        assertThat(m.get("catalog")).containsExactlyInAnyOrder("common", "admin");
        assertThat(m.get("timeline")).doesNotContain("catalog");
        assertThat(m.get("statuspage")).doesNotContain("people", "context", "actions");
        assertThat(m.get("reporting")).doesNotContain("integrations", "app");
        assertThat(m.get("integrations")).doesNotContain("app").contains("reporting", "pir");
        assertThat(m.get("app")).contains("integrations", "reporting");
    }

    @Test
    void pomsStayWithinTheMatrix() throws Exception {
        assertThat(DependencyMatrix.pomViolations(Path.of(".."), DependencyMatrix.ALLOWED_DEPS)).isEmpty();
    }

    @Test
    void bytecodeStaysWithinTheMatrix() {
        DependencyMatrix.bytecodeMatchesMatrix(ArchSupport.ROOT, DependencyMatrix.ALLOWED_DEPS).check(MAIN);
    }

    @Test
    void crossModuleReferencesUseOnlyApiPackages() {
        DependencyMatrix.onlyApiPackagesAcrossModules(ArchSupport.ROOT).check(MAIN);
    }

    @Test
    void matrixRuleFailsWhenCatalogUsesIncident() {
        failsOn(DependencyMatrix.bytecodeMatchesMatrix(MATRIX_ROOT, DependencyMatrix.ALLOWED_DEPS), "catalog -> incident");
    }

    @Test
    void featureModuleMayNotDependOnIntegrations() {
        failsOn(DependencyMatrix.bytecodeMatchesMatrix(MATRIX_ROOT, DependencyMatrix.ALLOWED_DEPS), "people -> integrations");
    }

    @Test
    void internalAccessAcrossModulesFails() {
        failsOn(DependencyMatrix.onlyApiPackagesAcrossModules(MATRIX_ROOT), "catalog uses non-api code of admin");
    }

    @Test
    void apiSubpackagesCountAsApi() {
        assertThatThrownBy(() -> DependencyMatrix.onlyApiPackagesAcrossModules(MATRIX_ROOT).check(FIXTURES))
                .hasMessageNotContaining("non-api code of incident");
    }
}
