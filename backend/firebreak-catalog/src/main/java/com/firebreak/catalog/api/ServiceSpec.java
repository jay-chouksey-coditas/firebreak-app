package com.firebreak.catalog.api;

import java.util.List;

/** One service of an import file (specs 7.1). The file is the full desired state: omitted optionals are cleared. */
public record ServiceSpec(
        String key,
        String name,
        String owningTeam,
        String tier,
        List<String> dependsOn,
        OnCallSpec onCall,
        List<RunbookSpec> runbooks,
        List<AlertMatchSpec> alertMatch) {

    public ServiceSpec {
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        runbooks = runbooks == null ? List.of() : List.copyOf(runbooks);
        alertMatch = alertMatch == null ? List.of() : List.copyOf(alertMatch);
    }
}
