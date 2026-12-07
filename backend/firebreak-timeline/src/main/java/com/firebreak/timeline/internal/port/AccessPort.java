package com.firebreak.timeline.internal.port;

import com.firebreak.common.IncidentId;

/**
 * Who may see or change one incident's timeline, decided for the caller of the current request (FR-DEC-07, NFR-08). Both
 * methods use the same 404 for "missing" and "not visible", so a restricted incident cannot be detected.
 */
public interface AccessPort {

    /**
     * @throws com.firebreak.common.NotFoundException when the incident is unknown, of another organisation, or restricted and
     *                                                the caller is no member
     * @throws com.firebreak.common.ForbiddenException when the caller lacks the organisation capability to see incidents
     */
    void requireView(IncidentId incident);

    /**
     * View access plus the right to act in the incident: an Admin or Responder seat, or a participant who was paged in
     * without a seat (FR-ADM-06).
     *
     * @throws com.firebreak.common.NotFoundException  as {@link #requireView}
     * @throws com.firebreak.common.ForbiddenException when the caller can see the incident but not act in it
     */
    void requireEdit(IncidentId incident);
}
