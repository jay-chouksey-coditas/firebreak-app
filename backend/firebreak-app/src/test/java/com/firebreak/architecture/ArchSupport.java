package com.firebreak.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;

/** Shared helpers for the architecture rules. Rules take a root package so they can also run on fixtures. */
final class ArchSupport {

    static final String ROOT = "com.firebreak";
    static final String FIXTURES = "com.firebreak.archfixtures";

    private ArchSupport() {}

    /** Production classes only (tests, including the fixtures, are excluded). */
    static JavaClasses mainClasses() {
        return new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    /** One fixture set. Fixtures live in test sources and deliberately break rules. */
    static JavaClasses fixtures(String set) {
        return new ClassFileImporter().importPackages(FIXTURES + "." + set);
    }

    static String commonPackage(String root) {
        return root + ".common";
    }

    /** Name of the module a class belongs to: the first package segment under {@code root}, or null. */
    static String moduleOf(String root, JavaClass c) {
        return moduleOfPackage(root, c.getPackageName());
    }

    static String moduleOfPackage(String root, String pkg) {
        if (!pkg.startsWith(root + ".")) {
            return null;
        }
        String rest = pkg.substring(root.length() + 1);
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    static List<String> words(String identifier) {
        return List.of(identifier.split("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|_"));
    }
}
