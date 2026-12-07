package com.firebreak.people.internal.port;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;

/** Seatless participation and provisional users (FR-ADM-06, decision A7), from admin.api.PagedParticipation. */
public interface PagedParticipationPort {

    UserId provisionPagedUser(OrgId org, String email, String name, IncidentId incident);

    void grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt);

    void endPagedParticipation(OrgId org, UserId user, IncidentId incident);
}
