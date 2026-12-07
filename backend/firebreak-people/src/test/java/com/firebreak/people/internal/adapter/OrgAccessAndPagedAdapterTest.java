package com.firebreak.people.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.PagedParticipation;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** PPL-T14: OrgAccessPort over AccessPolicy and PagedParticipationPort over admin.api.PagedParticipation. */
class OrgAccessAndPagedAdapterTest {

    final OrgId org = new OrgId(UUID.randomUUID());
    final UserId user = new UserId(UUID.randomUUID());
    final IncidentId incident = new IncidentId(UUID.randomUUID());

    @Test
    void accessDecisionsAreRelayedAndSeatsFollowTheRole() {
        AccessPolicy policy = mock(AccessPolicy.class);
        var adapter = new OrgAccessAdapter(policy);
        Actor actor = new Actor.UserActor(user);
        when(policy.can(org, actor, Capability.ACT_IN_INCIDENT)).thenReturn(true);
        when(policy.can(org, actor, Capability.CONFIGURE_ORG)).thenReturn(false);
        assertThat(adapter.can(org, actor, Capability.ACT_IN_INCIDENT)).isTrue();
        assertThat(adapter.can(org, actor, Capability.CONFIGURE_ORG)).isFalse();
        for (OrgRole r : OrgRole.values()) {
            when(policy.roleOf(org, user)).thenReturn(r);
            assertThat(adapter.hasSeat(org, user)).as(r.name()).isEqualTo(r != OrgRole.VIEWER);
        }
    }

    @Test
    void pagedParticipationCallsAreRelayed() {
        PagedParticipation paged = mock(PagedParticipation.class);
        var adapter = new PagedParticipationAdapter(paged);
        UserId provisional = new UserId(UUID.randomUUID());
        when(paged.provisionPagedUser(org, "x@example.test", "X", incident)).thenReturn(provisional);
        assertThat(adapter.provisionPagedUser(org, "x@example.test", "X", incident)).isEqualTo(provisional);
        Instant at = Instant.parse("2026-12-04T10:00:00Z");
        adapter.grantPagedParticipation(org, user, incident, at);
        adapter.endPagedParticipation(org, user, incident);
        verify(paged).grantPagedParticipation(org, user, incident, at);
        verify(paged).endPagedParticipation(org, user, incident);
    }
}
