package com.firebreak.catalog.api;

import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;

public record ServiceSummary(
        ServiceId id,
        String key,
        String name,
        TeamId owningTeamId,
        Tier tier,
        ServiceStatus status,
        boolean ownerMissing) {
}
