package com.firebreak.people.api;

import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.Objects;
import java.util.UUID;

/** What a page addresses: a person, a team or a service. */
public record PageTarget(TargetType type, UUID id) {

    public PageTarget {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
    }

    public static PageTarget person(UserId user) {
        return new PageTarget(TargetType.PERSON, user.value());
    }

    public static PageTarget team(TeamId team) {
        return new PageTarget(TargetType.TEAM, team.value());
    }

    public static PageTarget service(ServiceId service) {
        return new PageTarget(TargetType.SERVICE, service.value());
    }
}
