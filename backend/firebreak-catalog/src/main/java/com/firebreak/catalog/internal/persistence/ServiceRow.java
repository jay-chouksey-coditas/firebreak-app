package com.firebreak.catalog.internal.persistence;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.time.Instant;

/** The core columns of a service (children are loaded separately). */
public record ServiceRow(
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
        Instant updatedAt) {

    public boolean active() {
        return status == ServiceStatus.ACTIVE;
    }
}
