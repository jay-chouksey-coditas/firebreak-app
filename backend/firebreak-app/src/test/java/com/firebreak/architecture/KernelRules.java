package com.firebreak.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.firebreak.common.RequestContext;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** What the shared kernel may and may not contain (specs section 1, acceptance criteria AC1, AC2, AC6). */
final class KernelRules {

    static final Set<String> SHARED_IDS = Set.of("OrgId", "UserId", "TeamId", "ServiceId", "IncidentId");

    /** Words that mean a product-area concept, which belongs in that area's module. */
    static final Set<String> PRODUCT_WORDS = Set.of("State", "Severity", "Role", "Template", "Checklist",
            "StatusPage", "Component", "Seat", "Pir", "Hypothesis", "Evidence", "Cadence", "Approval");

    /** The spec itself mandates these names, so they are not product concepts (KRN-014, KRN-015). */
    private static final Set<String> SPEC_MANDATED_MEMBERS = Set.of("SystemActor.component");

    private KernelRules() {}

    private static DescribedPredicate<JavaAnnotation<?>> springStereotype() {
        return DescribedPredicate.describe("a Spring stereotype", a ->
                a.getRawType().isEquivalentTo(Component.class) || a.getRawType().isAnnotatedWith(Component.class));
    }

    static ArchRule noSpringBeans(String root) {
        return noClasses().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().beAnnotatedWith(springStereotype())
                .because("common holds no beans with behaviour (specs 1)")
                .allowEmptyShould(true);
    }

    static ArchRule noBeanMethods(String root) {
        return noMethods().that().areDeclaredInClassesThat().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().beAnnotatedWith(org.springframework.context.annotation.Bean.class)
                .allowEmptyShould(true);
    }

    static ArchRule noPersistence(String root) {
        return noClasses().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().dependOnClassesThat().resideInAnyPackage("jakarta.persistence..", "org.springframework.data..",
                        "org.springframework.jdbc..", "java.sql..", "javax.sql..")
                .allowEmptyShould(true);
    }

    static ArchRule noWebOrHttp(String root) {
        return noClasses().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.web..",
                        "org.springframework.http..", "java.net.http..")
                .allowEmptyShould(true);
    }

    static ArchRule onlyJdkAndModulith(String root) {
        String common = ArchSupport.commonPackage(root);
        return classes().that().resideInAPackage(common + "..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", common + "..", "org.springframework.modulith..")
                .allowEmptyShould(true);
    }

    static ArchRule noEventPublishingOrListening(String root) {
        return noClasses().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().dependOnClassesThat().haveFullyQualifiedName("org.springframework.context.ApplicationEventPublisher")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.context.event.EventListener")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.transaction.event.TransactionalEventListener")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.modulith.events.ApplicationModuleListener")
                .allowEmptyShould(true);
    }

    static ArchRule noOtherModules(String root) {
        return noClasses().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should().dependOnClassesThat(DescribedPredicate.describe("belong to another Firebreak module", (JavaClass c) -> {
                    String module = ArchSupport.moduleOfPackage(root, c.getPackageName());
                    return module != null && !module.equals("common");
                }))
                .allowEmptyShould(true);
    }

    static ArchRule onlyFiveSharedIds(String root) {
        return classes().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .and().haveSimpleNameEndingWith("Id")
                .should(new ArchCondition<JavaClass>("be one of the five shared ids") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        if (!SHARED_IDS.contains(c.getSimpleName())) {
                            events.add(SimpleConditionEvent.violated(c, c.getName() + " is not a shared id"));
                        }
                    }
                })
                .because("other ids live in the owning module's api (specs 2)")
                .allowEmptyShould(true);
    }

    static ArchRule noProductConcepts(String root) {
        return classes().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should(new ArchCondition<JavaClass>("not name product-area concepts") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        check(c, c.getSimpleName(), "class", events);
                        for (JavaField f : c.getFields()) {
                            check(c, f.getName(), "field/constant", events);
                        }
                        for (JavaMethod m : c.getMethods()) {
                            check(c, m.getName(), "method", events);
                        }
                    }

                    private void check(JavaClass owner, String name, String kind, ConditionEvents events) {
                        if (SPEC_MANDATED_MEMBERS.contains(owner.getSimpleName() + "." + name)) {
                            return;
                        }
                        for (String w : ArchSupport.words(name)) {
                            String cap = w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase();
                            if (PRODUCT_WORDS.contains(cap) && !SPEC_MANDATED_MEMBERS.contains(owner.getSimpleName() + "." + name)) {
                                events.add(SimpleConditionEvent.violated(owner,
                                        owner.getName() + ": " + kind + " '" + name + "' is a product-area concept"));
                            }
                        }
                    }
                })
                .because("product concepts belong in the owning module's api (AC1)")
                .allowEmptyShould(true);
    }

    /** Nobody but app may implement {@link RequestContext} (decision K2). */
    static ArchRule requestContextImplementedOnlyInApp(String root) {
        return classes().that().implement(RequestContext.class).and().areNotInterfaces()
                .should().resideInAPackage(root + ".app..")
                .because("RequestContext is implemented in firebreak-app using admin.api (K2)")
                .allowEmptyShould(true);
    }

    static ArchRule immutable(String root) {
        return classes().that().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .should(new ArchCondition<JavaClass>("have only final instance fields and no setters") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        for (JavaField f : c.getFields()) {
                            if (!f.getModifiers().contains(JavaModifier.STATIC) && !f.getModifiers().contains(JavaModifier.FINAL)) {
                                events.add(SimpleConditionEvent.violated(f, f.getFullName() + " is not final"));
                            }
                        }
                        for (JavaMethod m : c.getMethods()) {
                            if (m.getName().startsWith("set") && m.getModifiers().contains(JavaModifier.PUBLIC)
                                    && !m.getModifiers().contains(JavaModifier.STATIC)) {
                                events.add(SimpleConditionEvent.violated(m, m.getFullName() + " looks like a setter"));
                            }
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    static ArchRule noStaticTimeHelpers(String root) {
        return methods().that().areDeclaredInClassesThat().resideInAPackage(ArchSupport.commonPackage(root) + "..")
                .and().areStatic()
                .should().haveNameNotMatching("now.*|currentTime.*")
                .because("modules inject java.time.Clock directly (CLK-005)")
                .allowEmptyShould(true);
    }

    static List<ArchRule> all(String root) {
        return List.of(noSpringBeans(root), noBeanMethods(root), noPersistence(root), noWebOrHttp(root),
                onlyJdkAndModulith(root), noEventPublishingOrListening(root), noOtherModules(root),
                onlyFiveSharedIds(root), noProductConcepts(root), requestContextImplementedOnlyInApp(root),
                immutable(root), noStaticTimeHelpers(root));
    }
}
