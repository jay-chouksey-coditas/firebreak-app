package com.firebreak.catalog.support;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Test double for the admin access policy: capabilities per actor and organisation, set directly by the test. */
public final class FakeAccessPolicy implements AccessPolicy {

    private final Map<String, Set<Capability>> grants = new HashMap<>();

    private static String key(OrgId org, Actor actor) {
        return org.value() + "/" + actor;
    }

    public void admin(OrgId org, Actor actor) {
        grants.put(key(org, actor), EnumSet.of(Capability.MANAGE_CATALOG, Capability.EDIT_OWNED_SERVICE_LINKS,
                Capability.VIEW_INCIDENTS));
    }

    public void responder(OrgId org, Actor actor) {
        grants.put(key(org, actor), EnumSet.of(Capability.EDIT_OWNED_SERVICE_LINKS, Capability.VIEW_INCIDENTS));
    }

    public void viewer(OrgId org, Actor actor) {
        grants.put(key(org, actor), EnumSet.of(Capability.VIEW_INCIDENTS));
    }

    public void revoke(OrgId org, Actor actor) {
        grants.remove(key(org, actor));
    }

    @Override
    public OrgRole roleOf(OrgId org, UserId user) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean can(OrgId org, Actor actor, Capability cap) {
        return grants.getOrDefault(key(org, actor), Set.of()).contains(cap);
    }

    @Override
    public void require(OrgId org, Actor actor, Capability cap) {
        if (!can(org, actor, cap)) {
            throw new ForbiddenException("no");
        }
    }

    @Override
    public boolean canActInIncident(OrgId org, Actor actor, IncidentId incident) {
        return false;
    }
}
