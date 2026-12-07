package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import java.util.List;

/** Members of an incident (FR-DEC-07, FR-ADM-06). */
public interface IncidentMembershipService {

    /**
     * Adds a member. Adding an existing member changes nothing, except that PAGED upgrades an INVITED or ROLE_ASSIGNED
     * row so the paged user can act. BREAK_GLASS is not allowed here, use {@link #breakGlassJoin}.
     */
    void addMember(IncidentId incident, UserId user, MemberSource source);

    /** @throws com.firebreak.common.ConflictException when it would remove the last member of a RESTRICTED incident */
    void removeMember(IncidentId incident, UserId user);

    List<IncidentMemberView> members(IncidentId incident);

    /**
     * An Admin who is not a member joins a RESTRICTED incident (decision B6). Anyone else, an unknown number or a
     * standard incident gets the same NotFoundException.
     */
    IncidentMemberView breakGlassJoin(long incidentNumber, String reason);
}
