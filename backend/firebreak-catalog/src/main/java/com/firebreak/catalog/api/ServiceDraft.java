package com.firebreak.catalog.api;

import com.firebreak.common.TeamId;
import java.util.List;

/** The writable attributes of a service. {@code key} is required on create and ignored on update. */
public record ServiceDraft(
        String key,
        String name,
        TeamId owningTeamId,
        Tier tier,
        OnCallReference onCallRef,
        List<AlertMatchRule> alertMatchRules) {

    public ServiceDraft {
        alertMatchRules = alertMatchRules == null ? List.of() : List.copyOf(alertMatchRules);
    }
}
