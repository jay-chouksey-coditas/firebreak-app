package com.firebreak.admin.api;

import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;

/** Org-level access decisions. All methods are tenant-scoped. */
public interface AccessPolicy {

    OrgRole roleOf(OrgId org, UserId user);

    boolean can(OrgId org, Actor actor, Capability cap);

    /** @throws ForbiddenException if the actor lacks the capability */
    void require(OrgId org, Actor actor, Capability cap);

    /**
     * True if the actor's role has ACT_IN_INCIDENT or an open paged-participation grant exists for that incident.
     * Does not check incident restriction; {@code incident.api.IncidentAccess} combines both.
     */
    boolean canActInIncident(OrgId org, Actor actor, IncidentId incident);
}
