package com.firebreak.people.internal.adapter;

import com.firebreak.common.FirebreakException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.IncidentAccess;
import com.firebreak.incident.api.IncidentMembershipService;
import com.firebreak.incident.api.IncidentQueryService;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.SeverityService;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.people.internal.port.IncidentPort;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** IncidentPort over incident.api. */
@Component
class IncidentAdapter implements IncidentPort {

    private final IncidentAccess access;
    private final IncidentMembershipService membership;
    private final IncidentQueryService query;
    private final SeverityService severities;

    IncidentAdapter(IncidentAccess access, IncidentMembershipService membership, IncidentQueryService query, SeverityService severities) {
        this.access = access;
        this.membership = membership;
        this.query = query;
        this.severities = severities;
    }

    static boolean ended(IncidentState s) {
        return s == IncidentState.RESOLVED || s == IncidentState.POST_INCIDENT_REVIEW || s == IncidentState.CLOSED
                || s == IncidentState.DECLINED;
    }

    @Override
    public Optional<IncidentInfo> incident(IncidentId id) {
        IncidentView v;
        try {
            v = query.get(id);
        } catch (FirebreakException e) {
            return Optional.empty();
        }
        return Optional.of(new IncidentInfo(v.id(), v.orgId(), v.number(), v.title(), severityKey(v), v.visibility() == Visibility.RESTRICTED,
                ended(v.state()), v.affectedServiceIds()));
    }

    private String severityKey(IncidentView v) {
        if (v.severityId() == null) {
            return "unknown";
        }
        try {
            return severities.list(true).stream().filter(s -> s.id().equals(v.severityId())).map(SeverityView::key).findFirst()
                    .orElse("unknown");
        } catch (FirebreakException e) {
            return "unknown";
        }
    }

    @Override
    public boolean canView(IncidentId id, UserId user) {
        return access.canView(id, user);
    }

    @Override
    public boolean canEdit(IncidentId id, UserId user) {
        return access.canEdit(id, user);
    }

    @Override
    public void requireView(IncidentId id) {
        access.requireView(id);
    }

    @Override
    public void requireEdit(IncidentId id) {
        access.requireEdit(id);
    }

    @Override
    public void addMember(IncidentId id, UserId user, MemberReason reason) {
        membership.addMember(id, user, reason == MemberReason.PAGED ? MemberSource.PAGED : MemberSource.ROLE_ASSIGNED);
    }
}
