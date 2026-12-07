package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.Relation;
import com.firebreak.catalog.api.ServiceContact;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-SUG-001..004/006/007/020..022/040..047, NFR-005. */
class ResponderSuggestionsIT {

    private final CatalogFixture f = new CatalogFixture();

    private ServiceView svc(String key, TeamId team, OnCallReference ref) {
        return f.admins.create(f.orgA, f.admin, new ServiceDraft(key, "Svc " + key, team, null, ref, List.of()));
    }

    private void dep(ServiceView from, ServiceView... to) {
        Set<ServiceId> ids = new HashSet<>(f.reload(from).dependsOn());
        for (ServiceView t : to) {
            ids.add(t.id());
        }
        f.admins.setDependencies(f.orgA, f.admin, from.id(), ids, f.reload(from).version());
    }

    @Test
    void affectedPlusDirectUpstreamAndDownstreamWithOwnersAndOnCall() {
        ServiceView a = svc("a", f.teamPay, new OnCallReference(OnCallTool.PAGERDUTY, "PX1", "PY1"));
        ServiceView b = svc("b", f.teamPlat, f.pagerDuty("PB"));
        ServiceView c = svc("c", f.teamPlat, null);
        ServiceView d = svc("d", f.teamPay, null);
        ServiceView e = svc("e", f.teamPlat, null);
        dep(a, b, c);
        dep(b, d);
        dep(e, a);

        List<ServiceContact> out = f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 1);
        assertThat(out).extracting(ServiceContact::serviceId).containsExactlyInAnyOrder(a.id(), b.id(), c.id(), e.id());
        ServiceContact self = out.stream().filter(x -> x.serviceId().equals(a.id())).findFirst().orElseThrow();
        assertThat(self.relation()).isEqualTo(Relation.AFFECTED);
        assertThat(self.distance()).isZero();
        assertThat(self.owningTeamId()).isEqualTo(f.teamPay);
        assertThat(self.onCallRef()).contains(new OnCallReference(OnCallTool.PAGERDUTY, "PX1", "PY1"));
        assertThat(out.stream().filter(x -> x.serviceId().equals(b.id())).findFirst().orElseThrow().relation())
                .isEqualTo(Relation.UPSTREAM);
        ServiceContact down = out.stream().filter(x -> x.serviceId().equals(e.id())).findFirst().orElseThrow();
        assertThat(down.relation()).isEqualTo(Relation.DOWNSTREAM);
        assertThat(down.distance()).isEqualTo(1);
        ServiceContact noRef = out.stream().filter(x -> x.serviceId().equals(c.id())).findFirst().orElseThrow();
        assertThat(noRef.onCallRef()).isEqualTo(Optional.empty());
        assertThat(noRef.owningTeamId()).isEqualTo(f.teamPlat);
        assertThat(out.get(0).serviceId()).isEqualTo(a.id());
    }

    @Test
    void depthZeroReturnsOnlyAffected() {
        ServiceView a = svc("a", f.teamPay, null);
        ServiceView b = svc("b", f.teamPay, null);
        dep(a, b);
        assertThat(f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 0)).extracting(ServiceContact::serviceId).containsExactly(a.id());
    }

    @Test
    void cycleNeighbourAppearsOnceAndAffectedNeighbourStaysAffected() {
        ServiceView a = svc("a", f.teamPay, null);
        ServiceView b = svc("b", f.teamPay, null);
        dep(a, b);
        dep(b, a);
        List<ServiceContact> out = f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 1);
        assertThat(out).hasSize(2);
        List<ServiceContact> both = f.suggestions.contactsFor(f.orgA, Set.of(a.id(), b.id()), 1);
        assertThat(both).hasSize(2).allMatch(x -> x.relation() == Relation.AFFECTED);
    }

    @Test
    void archivedNeighbourIsAbsentAndArchivedAffectedHasNoNeighbours() {
        ServiceView a = svc("a", f.teamPay, null);
        ServiceView b = svc("b", f.teamPay, null);
        dep(a, b);
        f.admins.archive(f.orgA, f.admin, b.id());
        assertThat(f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 1)).extracting(ServiceContact::serviceId).containsExactly(a.id());
        f.admins.restore(f.orgA, f.admin, b.id());
        f.admins.archive(f.orgA, f.admin, a.id());
        List<ServiceContact> out = f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 1);
        assertThat(out).extracting(ServiceContact::serviceId).containsExactly(a.id());
        assertThat(f.catalog.find(f.orgA, b.id())).isPresent();
    }

    @Test
    void crossOrgEmptyAndBadDepths() {
        ServiceView a = svc("a", f.teamPay, null);
        assertThat(f.suggestions.contactsFor(f.orgB, Set.of(a.id()), 1)).isEmpty();
        assertThat(f.suggestions.contactsFor(f.orgA, Set.of(), 1)).isEmpty();
        assertThat(f.suggestions.contactsFor(f.orgA, Set.of(new ServiceId(UUID.randomUUID())), 1)).isEmpty();
        for (int bad : new int[] {-1, 2}) {
            assertThatThrownBy(() -> f.suggestions.contactsFor(f.orgA, Set.of(a.id()), bad)).isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void largeNeighbourhoodIsFullyReturned() {
        ServiceView a = svc("hub", f.teamPay, null);
        Set<ServiceId> ups = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            ups.add(svc("up" + i, f.teamPlat, null).id());
        }
        f.admins.setDependencies(f.orgA, f.admin, a.id(), ups, 0);
        for (int i = 0; i < 300; i++) {
            ServiceView s = svc("dn" + i, f.teamPlat, null);
            f.admins.setDependencies(f.orgA, f.admin, s.id(), Set.of(a.id()), 0);
        }
        assertThat(f.suggestions.contactsFor(f.orgA, Set.of(a.id()), 1)).hasSize(401);
    }
}
