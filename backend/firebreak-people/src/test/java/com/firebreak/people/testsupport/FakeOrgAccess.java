package com.firebreak.people.testsupport;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.internal.port.OrgAccessPort;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Org roles per user; unknown users are Viewers of nothing. Non-user actors may do everything. */
public class FakeOrgAccess implements OrgAccessPort {

    private final Map<UserId, OrgRole> roles = new ConcurrentHashMap<>();

    public void role(UserId user, OrgRole role) {
        roles.put(user, role);
    }

    @Override
    public OrgRole roleOf(OrgId org, UserId user) {
        return roles.getOrDefault(user, OrgRole.VIEWER);
    }

    @Override
    public boolean can(OrgId org, Actor actor, Capability capability) {
        if (!(actor instanceof Actor.UserActor u)) {
            return true;
        }
        if (!roles.containsKey(u.userId())) {
            return false;
        }
        return switch (roles.get(u.userId())) {
            case ADMIN -> true;
            case RESPONDER -> capability == Capability.VIEW_INCIDENTS || capability == Capability.ACT_IN_INCIDENT
                    || capability == Capability.DECLARE_INCIDENT || capability == Capability.SUBSCRIBE;
            case VIEWER -> capability == Capability.VIEW_INCIDENTS || capability == Capability.SUBSCRIBE;
        };
    }
}
