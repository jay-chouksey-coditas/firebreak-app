package com.firebreak.admin.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.AuditEvent;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class AuditListenerArchTest {

    private static final JavaClasses ADMIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.admin");

    @Test
    void adminListensToNoOtherModulesEvents() {
        var listeners = ADMIN.stream().flatMap(c -> c.getMethods().stream())
                .filter(m -> m.isAnnotatedWith("org.springframework.modulith.events.ApplicationModuleListener"))
                .toList();
        assertThat(listeners).isNotEmpty();
        for (JavaMethod m : listeners) {
            assertThat(m.getRawParameterTypes()).as(m.getFullName()).hasSize(1);
            var type = m.getRawParameterTypes().get(0);
            // AuditEvent from every module, plus admin's own events (cache invalidation, ending sessions): never another module's.
            assertThat(type.isEquivalentTo(AuditEvent.class) || type.getPackageName().equals("com.firebreak.admin.api.events"))
                    .as(m.getFullName()).isTrue();
        }
    }
}
