package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;

/**
 * Who may see or change an incident (FR-DEC-07, NFR-08). Every module that returns incident data asks here.
 * STANDARD incidents: any user of the org can view; RESTRICTED: members only. Edit: view plus Admin/Responder role or
 * a member with source PAGED (FR-ADM-06). Admins are not implicit members of restricted incidents.
 */
public interface IncidentAccess {

    /** False for an unknown incident or a user outside the incident organisation. Needs no request context. */
    boolean canView(IncidentId incident, UserId user);

    boolean canEdit(IncidentId incident, UserId user);

    /** @throws com.firebreak.common.NotFoundException (the same one as for an unknown id) when the caller cannot view */
    void requireView(IncidentId incident);

    /**
     * @throws com.firebreak.common.NotFoundException when the caller cannot view
     * @throws com.firebreak.common.ForbiddenException when the caller can view but not edit
     */
    void requireEdit(IncidentId incident);
}
