package com.firebreak.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.firebreak.common.RequestContext;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** What only firebreak-app may do, and what it must not do (APP-T01; extends the common rules, which stay the base). */
final class AppRules {

    private AppRules() {}

    /** app holds no product controllers: only the stream endpoint (and web plumbing) may be a controller (ARCH-014). */
    static ArchRule appHoldsNoProductControllers(String root) {
        return classes().that().resideInAPackage(root + ".app..")
                .and().areMetaAnnotatedWith(Controller.class)
                .should().resideInAnyPackage(root + ".app.stream..", root + ".app.web..")
                .because("product endpoints live in their area module; app only serves the stream")
                .allowEmptyShould(true);
    }

    /** Nothing outside app may depend on app: modules never know the PushBroker, the security chain or the context (FAN-003). */
    static ArchRule nothingDependsOnApp(String root) {
        return noClasses().that().resideOutsideOfPackage(root + ".app..")
                .should().dependOnClassesThat().resideInAPackage(root + ".app..")
                .allowEmptyShould(true);
    }

    /** Server-sent events are app's business; a module that streams on its own would bypass the access filter (FAN-003). */
    static ArchRule onlyAppStreamsSse(String root) {
        return noClasses().that().resideOutsideOfPackage(root + ".app..")
                .should().dependOnClassesThat().areAssignableTo(SseEmitter.class)
                .allowEmptyShould(true);
    }

    /** Exactly one non-interface implementation of RequestContext, and it lives in app (K2, CTX-011). */
    static ArchRule singleRequestContextImplementation(String root) {
        return classes().that().implement(RequestContext.class).and().areNotInterfaces()
                .should(new ArchCondition<JavaClass>("be the only RequestContext implementation, in " + root + ".app") {
                    private final List<String> seen = new ArrayList<>();

                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        seen.add(c.getName());
                        if (!c.getPackageName().startsWith(root + ".app")) {
                            events.add(SimpleConditionEvent.violated(c, c.getName() + " implements RequestContext outside app"));
                        }
                    }

                    @Override
                    public void finish(ConditionEvents events) {
                        if (seen.size() > 1) {
                            events.add(SimpleConditionEvent.violated(seen, "more than one RequestContext implementation: " + seen));
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    static List<ArchRule> all(String root) {
        return List.of(appHoldsNoProductControllers(root), nothingDependsOnApp(root), onlyAppStreamsSse(root),
                singleRequestContextImplementation(root));
    }
}
