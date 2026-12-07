package com.firebreak.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;

/** The shared kernel stays small, passive and free of product concepts (AC1, AC2, AC6). */
class KernelRulesTest {

    private static final JavaClasses MAIN = ArchSupport.mainClasses();
    private static final String KERNEL_FIXTURES_ROOT = ArchSupport.FIXTURES + ".kernel";
    private static final JavaClasses FIXTURES = ArchSupport.fixtures("kernel");

    @Test
    void everySharedTypeExists() throws Exception {
        for (String name : List.of("OrgId", "UserId", "TeamId", "ServiceId", "IncidentId", "DomainEvent", "IncidentEvent",
                "Actor", "Actor$UserActor", "Actor$SystemActor", "Actor$IntegrationActor", "AuditEvent", "RequestContext",
                "FirebreakException", "NotFoundException", "ForbiddenException", "ConflictException",
                "ValidationException", "ApiError")) {
            assertThat(Class.forName("com.firebreak.common." + name)).isNotNull();
        }
    }

    @Test
    void commonIsAnOpenModule() throws Exception {
        var pkg = Class.forName("com.firebreak.common.package-info");
        assertThat(pkg.getAnnotation(ApplicationModule.class).type()).isEqualTo(ApplicationModule.Type.OPEN);
    }

    @Test
    void commonPomHasNoFirebreakOrExtraCompileDependency() throws Exception {
        String pom = java.nio.file.Files.readString(java.nio.file.Path.of("..", "firebreak-common", "pom.xml"));
        String deps = pom.substring(pom.indexOf("<dependencies>"));
        assertThat(deps).doesNotContain("com.firebreak");
        for (String block : deps.split("</dependency>")) {
            if (block.contains("<artifactId>") && !block.contains("<scope>test</scope>")) {
                assertThat(block).contains("spring-modulith-api");
            }
        }
    }

    @Test
    void realCommonSatisfiesEveryKernelRule() {
        for (ArchRule rule : KernelRules.all(ArchSupport.ROOT)) {
            rule.check(MAIN);
        }
    }

    private static void failsOn(ArchRule rule, String offender) {
        assertThatThrownBy(() -> rule.check(FIXTURES)).isInstanceOf(AssertionError.class).hasMessageContaining(offender);
    }

    @Test
    void springBeanRuleFailsOnFixture() {
        failsOn(KernelRules.noSpringBeans(KERNEL_FIXTURES_ROOT), "BeanInCommon");
    }

    @Test
    void productConceptRuleFailsOnFixture() {
        failsOn(KernelRules.noProductConcepts(KERNEL_FIXTURES_ROOT), "IncidentSeverity");
    }

    @Test
    void otherModuleRuleFailsOnFixture() {
        failsOn(KernelRules.noOtherModules(KERNEL_FIXTURES_ROOT), "UsesIncidentModule");
    }

    @Test
    void moduleSpecificIdRuleFailsOnFixture() {
        failsOn(KernelRules.onlyFiveSharedIds(KERNEL_FIXTURES_ROOT), "ActionId");
    }

    @Test
    void onlyJdkAndModulithRuleFailsOnFixture() {
        failsOn(KernelRules.onlyJdkAndModulith(KERNEL_FIXTURES_ROOT), "BeanInCommon");
    }

    @Test
    void requestContextRuleFailsOnFixture() {
        failsOn(KernelRules.requestContextImplementedOnlyInApp(KERNEL_FIXTURES_ROOT), "AdminRequestContext");
    }
}
