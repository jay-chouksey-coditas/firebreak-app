package com.firebreak.people.internal.port;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;

/** Organisation-level access decisions, from admin.api.AccessPolicy. */
public interface OrgAccessPort {

    OrgRole roleOf(OrgId org, UserId user);

    boolean can(OrgId org, Actor actor, Capability capability);

    /** Admin and Responder use a paid seat; a Viewer does not. */
    default boolean hasSeat(OrgId org, UserId user) {
        OrgRole r = roleOf(org, user);
        return r == OrgRole.ADMIN || r == OrgRole.RESPONDER;
    }
}
