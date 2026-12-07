package com.firebreak.people.internal.adapter;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.internal.port.OrgAccessPort;
import org.springframework.stereotype.Component;

/** OrgAccessPort over admin.api.AccessPolicy. */
@Component
class OrgAccessAdapter implements OrgAccessPort {

    private final AccessPolicy policy;

    OrgAccessAdapter(AccessPolicy policy) {
        this.policy = policy;
    }

    @Override
    public OrgRole roleOf(OrgId org, UserId user) {
        return policy.roleOf(org, user);
    }

    @Override
    public boolean can(OrgId org, Actor actor, Capability capability) {
        return policy.can(org, actor, capability);
    }
}
