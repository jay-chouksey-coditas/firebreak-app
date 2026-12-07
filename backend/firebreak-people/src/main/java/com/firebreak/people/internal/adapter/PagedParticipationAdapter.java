package com.firebreak.people.internal.adapter;

import com.firebreak.admin.api.PagedParticipation;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.internal.port.PagedParticipationPort;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** PagedParticipationPort over admin.api.PagedParticipation. */
@Component
class PagedParticipationAdapter implements PagedParticipationPort {

    private final PagedParticipation paged;

    PagedParticipationAdapter(PagedParticipation paged) {
        this.paged = paged;
    }

    @Override
    public UserId provisionPagedUser(OrgId org, String email, String name, IncidentId incident) {
        return paged.provisionPagedUser(org, email, name, incident);
    }

    @Override
    public void grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt) {
        paged.grantPagedParticipation(org, user, incident, pagedAt);
    }

    @Override
    public void endPagedParticipation(OrgId org, UserId user, IncidentId incident) {
        paged.endPagedParticipation(org, user, incident);
    }
}
