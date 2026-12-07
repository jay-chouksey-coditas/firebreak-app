package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.IncidentAccess;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import org.springframework.stereotype.Service;

/**
 * The one place that decides who may see or change an incident (FR-DEC-07, NFR-08). Users are judged by their org role and
 * membership; an API key counts as a Responder-or-Admin only for standard incidents (it is never a member); a system
 * component acts with full access inside its own organisation. A hidden incident always looks like a missing one.
 */
@Service
public class IncidentAccessImpl implements IncidentAccess {

    /** Same message and code for "missing" and "not visible": a restricted incident must not be detectable. */
    public static NotFoundException notFound() {
        return new NotFoundException("Incident not found");
    }

    private final IncidentRepository incidents;
    private final MemberRepository members;
    private final AccessPolicy access;
    private final Caller caller;

    public IncidentAccessImpl(IncidentRepository incidents, MemberRepository members, AccessPolicy access, Caller caller) {
        this.incidents = incidents;
        this.members = members;
        this.access = access;
        this.caller = caller;
    }

    @Override
    public boolean canView(IncidentId incident, UserId user) {
        return incidents.header(incident).map(h -> canView(h.orgId(), new Actor.UserActor(user), incident, h.visibility())).orElse(false);
    }

    @Override
    public boolean canEdit(IncidentId incident, UserId user) {
        return incidents.header(incident).map(h -> canEdit(h.orgId(), new Actor.UserActor(user), incident, h.visibility())).orElse(false);
    }

    @Override
    public void requireView(IncidentId incident) {
        OrgId org = caller.org();
        var header = incidents.header(incident).filter(h -> h.orgId().equals(org)).orElseThrow(IncidentAccessImpl::notFound);
        if (!canView(org, caller.actor(), incident, header.visibility())) {
            throw notFound();
        }
    }

    @Override
    public void requireEdit(IncidentId incident) {
        requireView(incident);
        var header = incidents.header(incident).orElseThrow(IncidentAccessImpl::notFound);
        if (!canEdit(caller.org(), caller.actor(), incident, header.visibility())) {
            throw new ForbiddenException("You do not have permission to change this incident");
        }
    }

    /** View check for an actor of {@code org}, when the incident visibility is already known. */
    public boolean canView(OrgId org, Actor actor, IncidentId incident, Visibility visibility) {
        return switch (actor) {
            case Actor.UserActor u -> {
                if (role(org, u.userId()) == null) {
                    yield false;
                }
                yield visibility == Visibility.STANDARD || members.find(incident, u.userId()).isPresent();
            }
            case Actor.IntegrationActor i -> visibility == Visibility.STANDARD && access.can(org, actor, Capability.VIEW_INCIDENTS);
            case Actor.SystemActor s -> true;
        };
    }

    /** Edit check: view plus Admin/Responder role, or a PAGED member (FR-ADM-06). */
    public boolean canEdit(OrgId org, Actor actor, IncidentId incident, Visibility visibility) {
        if (!canView(org, actor, incident, visibility)) {
            return false;
        }
        return switch (actor) {
            case Actor.UserActor u -> {
                OrgRole role = role(org, u.userId());
                yield role == OrgRole.ADMIN || role == OrgRole.RESPONDER
                        || members.sourceOf(incident, u.userId()).filter(s -> s == MemberSource.PAGED).isPresent();
            }
            case Actor.IntegrationActor i -> access.can(org, actor, Capability.ACT_IN_INCIDENT);
            case Actor.SystemActor s -> true;
        };
    }

    /** The user org role, or null for an unknown, inactive or other-organisation user. */
    public OrgRole role(OrgId org, UserId user) {
        try {
            return access.roleOf(org, user);
        } catch (NotFoundException e) {
            return null;
        }
    }
}
