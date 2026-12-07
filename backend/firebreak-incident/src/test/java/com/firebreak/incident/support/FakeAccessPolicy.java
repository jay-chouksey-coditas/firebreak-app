package com.firebreak.incident.support;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Test double for the admin access policy: roles per user and organisation, capabilities derived from the role. */
public final class FakeAccessPolicy implements AccessPolicy {

    private final Map<String, OrgRole> roles = new HashMap<>();
    private final Map<String, Set<Capability>> integrations = new HashMap<>();

    private static String key(OrgId org, Object who) {
        return org.value() + "/" + who;
    }

    public void role(OrgId org, UserId user, OrgRole role) {
        roles.put(key(org, user.value()), role);
    }

    public void integration(OrgId org, Actor.IntegrationActor actor, Capability... caps) {
        integrations.put(key(org, actor), caps.length == 0 ? EnumSet.noneOf(Capability.class) : EnumSet.copyOf(List.of(caps)));
    }

    @Override
    public OrgRole roleOf(OrgId org, UserId user) {
        OrgRole r = roles.get(key(org, user.value()));
        if (r == null) {
            throw new NotFoundException("User not found");
        }
        return r;
    }

    @Override
    public boolean can(OrgId org, Actor actor, Capability cap) {
        if (actor instanceof Actor.UserActor u) {
            OrgRole r = roles.get(key(org, u.userId().value()));
            if (r == null) {
                return false;
            }
            return switch (r) {
                case ADMIN -> true;
                case RESPONDER -> cap == Capability.VIEW_INCIDENTS || cap == Capability.DECLARE_INCIDENT
                        || cap == Capability.ACT_IN_INCIDENT || cap == Capability.EDIT_PIR || cap == Capability.SUBSCRIBE;
                case VIEWER -> cap == Capability.VIEW_INCIDENTS || cap == Capability.SUBSCRIBE;
            };
        }
        if (actor instanceof Actor.IntegrationActor) {
            return integrations.getOrDefault(key(org, actor), Set.of()).contains(cap);
        }
        return true;
    }

    @Override
    public void require(OrgId org, Actor actor, Capability cap) {
        if (!can(org, actor, cap)) {
            throw new ForbiddenException("no");
        }
    }

    @Override
    public boolean canActInIncident(OrgId org, Actor actor, IncidentId incident) {
        return can(org, actor, Capability.ACT_IN_INCIDENT);
    }
}
