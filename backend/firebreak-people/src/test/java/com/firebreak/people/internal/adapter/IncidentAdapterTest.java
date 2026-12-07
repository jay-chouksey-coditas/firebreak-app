package com.firebreak.people.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.IncidentAccess;
import com.firebreak.incident.api.IncidentMembershipService;
import com.firebreak.incident.api.IncidentQueryService;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityService;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.people.internal.port.IncidentPort;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** PPL-T14: IncidentPort over incident.api (facts, ended states, access, membership). */
class IncidentAdapterTest {

    final IncidentAccess access = mock(IncidentAccess.class);
    final IncidentMembershipService membership = mock(IncidentMembershipService.class);
    final IncidentQueryService query = mock(IncidentQueryService.class);
    final SeverityService severities = mock(SeverityService.class);
    final IncidentAdapter adapter = new IncidentAdapter(access, membership, query, severities);
    final OrgId org = new OrgId(UUID.randomUUID());
    final IncidentId id = new IncidentId(UUID.randomUUID());
    final SeverityId sev = new SeverityId(UUID.randomUUID());

    private IncidentView view(IncidentState state, Visibility visibility, SeverityId severity, Set<ServiceId> services) {
        return new IncidentView(id, org, 7L, "Checkout latency", null, severity, state, visibility, services, null, null, null, null, null, null, null,
                false, false, 0, null, List.of(), 0, Instant.EPOCH, Instant.EPOCH);
    }

    @Test
    void factsCarryNumberTitleSeverityKeyRestrictedAndServices() {
        ServiceId svc = new ServiceId(UUID.randomUUID());
        when(query.get(id)).thenReturn(view(IncidentState.INVESTIGATING, Visibility.RESTRICTED, sev, Set.of(svc)));
        when(severities.list(true)).thenReturn(List.of(new SeverityView(sev, "SEV2", "Major", 2, "d", List.of(), false, true)));
        var info = adapter.incident(id).orElseThrow();
        assertThat(info.number()).isEqualTo(7L);
        assertThat(info.title()).isEqualTo("Checkout latency");
        assertThat(info.severity()).isEqualTo("SEV2");
        assertThat(info.restricted()).isTrue();
        assertThat(info.ended()).isFalse();
        assertThat(info.services()).containsExactly(svc);
    }

    @Test
    void severityIsUnknownWhenMissingOrNotListed() {
        when(query.get(id)).thenReturn(view(IncidentState.DECLARED, Visibility.STANDARD, null, Set.of()));
        assertThat(adapter.incident(id).orElseThrow().severity()).isEqualTo("unknown");
        when(query.get(id)).thenReturn(view(IncidentState.DECLARED, Visibility.STANDARD, sev, Set.of()));
        when(severities.list(true)).thenReturn(List.of());
        assertThat(adapter.incident(id).orElseThrow().severity()).isEqualTo("unknown");
        assertThat(adapter.incident(id).orElseThrow().restricted()).isFalse();
    }

    @Test
    void onlyResolvedAndLaterStatesAreEnded() {
        for (IncidentState s : IncidentState.values()) {
            boolean expected = s == IncidentState.RESOLVED || s == IncidentState.POST_INCIDENT_REVIEW || s == IncidentState.CLOSED
                    || s == IncidentState.DECLINED;
            assertThat(IncidentAdapter.ended(s)).as(s.name()).isEqualTo(expected);
        }
    }

    @Test
    void unknownOrInvisibleIncidentIsEmpty() {
        when(query.get(id)).thenThrow(new NotFoundException("Incident not found"));
        assertThat(adapter.incident(id)).isEmpty();
    }

    @Test
    void accessDecisionsAreRelayed() {
        UserId user = new UserId(UUID.randomUUID());
        when(access.canView(id, user)).thenReturn(true);
        when(access.canEdit(id, user)).thenReturn(false);
        assertThat(adapter.canView(id, user)).isTrue();
        assertThat(adapter.canEdit(id, user)).isFalse();
        adapter.requireView(id);
        adapter.requireEdit(id);
        verify(access).requireView(id);
        verify(access).requireEdit(id);
    }

    @Test
    void pagedUsersBecomePagedMembersAndRoleHoldersRoleAssignedMembers() {
        UserId user = new UserId(UUID.randomUUID());
        adapter.addMember(id, user, IncidentPort.MemberReason.PAGED);
        adapter.addMember(id, user, IncidentPort.MemberReason.ROLE_ASSIGNED);
        verify(membership).addMember(id, user, MemberSource.PAGED);
        verify(membership).addMember(id, user, MemberSource.ROLE_ASSIGNED);
    }
}
