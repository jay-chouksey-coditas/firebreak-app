package com.firebreak.incident.internal.service;

import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import org.springframework.stereotype.Component;

/** Loads an incident of the caller organisation and applies the access rules: hidden is 404, viewable but not editable is 403. */
@Component
public class IncidentGate {

    private final IncidentRepository incidents;
    private final IncidentAccessImpl access;
    private final Caller caller;

    public IncidentGate(IncidentRepository incidents, IncidentAccessImpl access, Caller caller) {
        this.incidents = incidents;
        this.access = access;
        this.caller = caller;
    }

    public Incident viewable(IncidentId id) {
        OrgId org = caller.org();
        Incident i = incidents.find(org, id).orElseThrow(IncidentAccessImpl::notFound);
        if (!access.canView(org, caller.actor(), id, i.visibility())) {
            throw IncidentAccessImpl.notFound();
        }
        return i;
    }

    public Incident editable(IncidentId id) {
        Incident i = viewable(id);
        if (!access.canEdit(caller.org(), caller.actor(), id, i.visibility())) {
            throw new ForbiddenException("You do not have permission to change this incident");
        }
        return i;
    }

    /**
     * Load without any access check, for system entry points (pir, integrations). The organisation is the caller one, or
     * the incident own when there is no request (an event listener).
     */
    public Incident system(IncidentId id) {
        OrgId org = caller.present() ? caller.org()
                : incidents.header(id).map(IncidentRepository.Header::orgId).orElseThrow(IncidentAccessImpl::notFound);
        return incidents.find(org, id).orElseThrow(IncidentAccessImpl::notFound);
    }
}
