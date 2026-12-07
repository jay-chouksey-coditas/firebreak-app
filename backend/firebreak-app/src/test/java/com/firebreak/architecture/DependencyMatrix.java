package com.firebreak.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Allowed module dependencies, specs section 3.2. The spec table is authoritative; the README's
 * shorter "depends only on common" sentence is the starting point, not the rule.
 */
final class DependencyMatrix {

    private static final Set<String> FEATURES = Set.of("admin", "catalog", "incident", "context", "people", "comms",
            "statuspage", "actions", "timeline", "pir", "reporting", "integrations");

    static final Map<String, Set<String>> ALLOWED_DEPS = Map.ofEntries(
            Map.entry("common", Set.of()),
            Map.entry("admin", Set.of("common")),
            Map.entry("catalog", Set.of("common", "admin")),
            Map.entry("incident", Set.of("common", "admin", "catalog")),
            Map.entry("context", Set.of("common", "admin", "catalog", "incident")),
            Map.entry("people", Set.of("common", "admin", "catalog", "incident", "context")),
            Map.entry("comms", Set.of("common", "admin", "catalog", "incident", "context", "people")),
            Map.entry("statuspage", Set.of("common", "admin", "catalog", "incident", "comms")),
            Map.entry("actions", Set.of("common", "admin", "catalog", "incident", "people", "context", "comms", "statuspage")),
            Map.entry("timeline", Set.of("common", "admin", "incident", "people", "context", "comms", "statuspage", "actions")),
            Map.entry("pir", Set.of("common", "admin", "catalog", "incident", "people", "context", "actions", "timeline")),
            Map.entry("reporting", everyFeatureExcept("integrations")),
            Map.entry("integrations", everyFeatureExcept()),
            Map.entry("app", everyFeatureExcept()));

    private DependencyMatrix() {}

    private static Set<String> everyFeatureExcept(String... excluded) {
        Set<String> all = new TreeSet<>(FEATURES);
        all.add("common");
        for (String e : excluded) {
            all.remove(e);
        }
        return all;
    }

    /** Bytecode: a module references only modules its matrix row allows (ARC-005). */
    static ArchRule bytecodeMatchesMatrix(String root, Map<String, Set<String>> allowed) {
        return classes().should(new ArchCondition<JavaClass>("only use modules allowed by the dependency matrix") {
            @Override
            public void check(JavaClass c, ConditionEvents events) {
                String from = ArchSupport.moduleOf(root, c);
                if (from == null || !allowed.containsKey(from)) {
                    return;
                }
                for (Dependency d : c.getDirectDependenciesFromSelf()) {
                    String to = ArchSupport.moduleOf(root, d.getTargetClass());
                    if (to != null && !to.equals(from) && !allowed.get(from).contains(to)) {
                        events.add(SimpleConditionEvent.violated(d, from + " -> " + to + " is not allowed: " + d.getDescription()));
                    }
                }
            }
        }).allowEmptyShould(true);
    }

    /** Cross-module references hit only {@code <area>.api..} or common (ARC-006, ARC-020). */
    static ArchRule onlyApiPackagesAcrossModules(String root) {
        return classes().should(new ArchCondition<JavaClass>("reach other modules only through their api package") {
            @Override
            public void check(JavaClass c, ConditionEvents events) {
                String from = ArchSupport.moduleOf(root, c);
                if (from == null) {
                    return;
                }
                for (Dependency d : c.getDirectDependenciesFromSelf()) {
                    String to = ArchSupport.moduleOf(root, d.getTargetClass());
                    if (to == null || to.equals(from) || to.equals("common")) {
                        continue;
                    }
                    String pkg = d.getTargetClass().getPackageName();
                    String apiPrefix = root + "." + to + ".api";
                    if (!(pkg.equals(apiPrefix) || pkg.startsWith(apiPrefix + "."))) {
                        events.add(SimpleConditionEvent.violated(d, from + " uses non-api code of " + to + ": " + d.getDescription()));
                    }
                }
            }
        }).allowEmptyShould(true);
    }

    /**
     * Maven: the {@code com.firebreak} dependencies a module POM declares (compile or runtime scope) must stay
     * within its matrix row. Returns violations as readable strings.
     */
    static List<String> pomViolations(Path backendDir, Map<String, Set<String>> allowed) throws IOException {
        List<String> violations = new ArrayList<>();
        Pattern dep = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL);
        for (var entry : allowed.entrySet()) {
            Path pom = backendDir.resolve("firebreak-" + entry.getKey()).resolve("pom.xml");
            if (!Files.exists(pom)) {
                continue;
            }
            Matcher m = dep.matcher(Files.readString(pom));
            while (m.find()) {
                String block = m.group(1);
                Matcher art = Pattern.compile("<artifactId>firebreak-([a-z]+)</artifactId>").matcher(block);
                Matcher scope = Pattern.compile("<scope>([a-z]+)</scope>").matcher(block);
                if (!art.find() || block.contains("<groupId>org.")) {
                    continue;
                }
                String target = art.group(1);
                String sc = scope.find() ? scope.group(1) : "compile";
                if ((sc.equals("compile") || sc.equals("runtime")) && !target.equals(entry.getKey())
                        && !entry.getValue().contains(target)) {
                    violations.add(entry.getKey() + " -> " + target + " (" + sc + ") in " + pom);
                }
            }
        }
        return violations;
    }
}
