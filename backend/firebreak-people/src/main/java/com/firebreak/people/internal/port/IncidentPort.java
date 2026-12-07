package com.firebreak.people.internal.port;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import java.util.Optional;
import java.util.Set;

/** Incident facts and access, from incident.api (specs 9). */
public interface IncidentPort {

    /** Empty when unknown or not visible to the caller. */
    Optional<IncidentInfo> incident(IncidentId id);

    boolean canView(IncidentId id, UserId user);

    boolean canEdit(IncidentId id, UserId user);

    /** @throws com.firebreak.common.NotFoundException when the caller cannot view (same as unknown) */
    void requireView(IncidentId id);

    /** @throws com.firebreak.common.ForbiddenException when the caller can view but not edit */
    void requireEdit(IncidentId id);

    void addMember(IncidentId id, UserId user, MemberReason reason);

    enum MemberReason { PAGED, ROLE_ASSIGNED }

    /** title is for display to members only; it never goes into a page of a restricted incident. */
    record IncidentInfo(IncidentId id, OrgId orgId, Long number, String title, String severity, boolean restricted, boolean ended,
            Set<ServiceId> services) {
    }
}
