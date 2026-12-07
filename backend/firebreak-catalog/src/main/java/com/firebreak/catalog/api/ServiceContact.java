package com.firebreak.catalog.api;

import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.Optional;

/** Owner and on-call reference of a service worth contacting. {@code people} resolves these to humans. */
public record ServiceContact(
        ServiceId serviceId,
        String name,
        Tier tier,
        Relation relation,
        int distance,
        TeamId owningTeamId,
        Optional<OnCallReference> onCallRef) {
}
