package com.firebreak.catalog.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Directory;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import org.springframework.stereotype.Component;

/**
 * Who may write the catalog (I10, decision B5): Admins everything; a Responder in the owning team only that
 * service's dependencies and runbook links. Rights and team membership are read on every call, never cached.
 */
@Component
public class CatalogAuthorization {

    private final AccessPolicy access;
    private final Directory directory;

    public CatalogAuthorization(AccessPolicy access, Directory directory) {
        this.access = access;
        this.directory = directory;
    }

    /** @throws ForbiddenException unless the actor may manage the catalog */
    public void requireAdmin(OrgId org, Actor actor) {
        if (!access.can(org, actor, Capability.MANAGE_CATALOG)) {
            throw new ForbiddenException("You do not have permission to change the service catalog");
        }
    }

    /** Cheap first check, before the service is loaded: the actor holds either link-editing right at all. */
    public void requireAnyLinkRight(OrgId org, Actor actor) {
        if (!access.can(org, actor, Capability.MANAGE_CATALOG) && !access.can(org, actor, Capability.EDIT_OWNED_SERVICE_LINKS)) {
            throw new ForbiddenException("You do not have permission to change this service");
        }
    }

    /** @throws ForbiddenException unless Admin, or a Responder who is a member of the owning team */
    public void requireLinkEditor(OrgId org, Actor actor, TeamId owningTeam) {
        if (access.can(org, actor, Capability.MANAGE_CATALOG)) {
            return;
        }
        if (access.can(org, actor, Capability.EDIT_OWNED_SERVICE_LINKS) && actor instanceof Actor.UserActor user
                && directory.teamsOf(org, user.userId()).stream().anyMatch(t -> t.id().equals(owningTeam))) {
            return;
        }
        throw new ForbiddenException("You do not have permission to change this service");
    }
}
