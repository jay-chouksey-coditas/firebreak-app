package com.firebreak.catalog.api;

import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** A service with its direct dependencies, runbook links and alert match rules. {@code warnings} is filled in v1. */
public record ServiceView(
        ServiceId id,
        OrgId orgId,
        String key,
        String name,
        TeamId owningTeamId,
        Tier tier,
        OnCallReference onCallRef,
        ServiceStatus status,
        boolean ownerMissing,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Set<ServiceId> dependsOn,
        List<RunbookLink> runbooks,
        List<AlertMatchRule> alertMatchRules,
        List<String> warnings) {

    public ServiceView {
        dependsOn = dependsOn == null ? Set.of() : Set.copyOf(dependsOn);
        runbooks = runbooks == null ? List.of() : List.copyOf(runbooks);
        alertMatchRules = alertMatchRules == null ? List.of() : List.copyOf(alertMatchRules);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
