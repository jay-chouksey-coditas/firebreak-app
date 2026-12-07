package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.ServiceDependenciesChanged;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.ServiceId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-DEP-001..008/020..028/040..046, AUTH-002/004/040/041/042/045, AUD-004, EVT-006. */
class CatalogAdminDependenciesTest {

    private final CatalogFixture f = new CatalogFixture();

    private ServiceView a() {
        return f.create("a");
    }

    private long version(ServiceView v) {
        return f.reload(v).version();
    }

    @Test
    void setReplaceAndClearPublishDiffs() {
        ServiceView a = a();
        ServiceView b = f.create("b");
        ServiceView c = f.create("c");
        ServiceView x = f.create("x");
        f.events.clear();

        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id(), c.id()), version(a));
        ServiceDependenciesChanged first = f.events.of(ServiceDependenciesChanged.class).get(0);
        assertThat(first.added()).containsExactlyInAnyOrder(b.id(), c.id());
        assertThat(first.removed()).isEmpty();

        f.events.clear();
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(c.id(), x.id()), version(a));
        ServiceDependenciesChanged second = f.events.of(ServiceDependenciesChanged.class).get(0);
        assertThat(second.added()).containsExactly(x.id());
        assertThat(second.removed()).containsExactly(b.id());
        assertThat(f.events.of(AuditEvent.class)).hasSize(1);

        f.events.clear();
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(), version(a));
        assertThat(f.events.of(ServiceDependenciesChanged.class).get(0).removed()).containsExactlyInAnyOrder(c.id(), x.id());
        assertThat(f.reload(a).dependsOn()).isEmpty();
    }

    @Test
    void cyclesAreAllowed() {
        ServiceView a = a();
        ServiceView b = f.create("b");
        ServiceView c = f.create("c");
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id()), version(a));
        f.admins.setDependencies(f.orgA, f.admin, b.id(), Set.of(a.id(), c.id()), version(b));
        f.admins.setDependencies(f.orgA, f.admin, c.id(), Set.of(a.id()), version(c));
        assertThat(f.reload(b).dependsOn()).containsExactlyInAnyOrder(a.id(), c.id());
    }

    @Test
    void limitIsOneHundred() {
        ServiceView a = a();
        Set<ServiceId> ids = new LinkedHashSet<>();
        for (int i = 0; i < 101; i++) {
            ids.add(f.create("s" + i).id());
        }
        List<ServiceId> list = new ArrayList<>(ids);
        f.admins.setDependencies(f.orgA, f.admin, a.id(), new LinkedHashSet<>(list.subList(0, 100)), version(a));
        assertThat(f.reload(a).dependsOn()).hasSize(100);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.admin, a.id(), ids, version(a)))
                .isInstanceOf(ValidationException.class);
        assertThat(f.reload(a).dependsOn()).hasSize(100);
    }

    @Test
    void selfUnknownArchivedAndOtherOrgTargetsAreRejectedWithoutPartialEdges() {
        ServiceView a = a();
        ServiceView good = f.create("good");
        ServiceView archived = f.create("old");
        f.admins.archive(f.orgA, f.admin, archived.id());
        com.firebreak.common.TeamId teamB = f.directory.addTeam(f.orgB, "t");
        ServiceView foreign = f.create(f.orgB, "foreign", "Foreign", teamB);
        long v = version(a);
        f.events.clear();

        for (Set<ServiceId> bad : List.of(Set.of(a.id()), Set.of(good.id(), a.id()), Set.of(good.id(), archived.id()),
                Set.of(good.id(), new ServiceId(UUID.randomUUID())), Set.of(good.id(), foreign.id()))) {
            assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.admin, a.id(), bad, v))
                    .isInstanceOf(ValidationException.class);
        }
        assertThat(f.reload(a).dependsOn()).isEmpty();
        assertThat(f.reload(a).version()).isEqualTo(v);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void existingEdgeToNowArchivedServiceMayBeKept() {
        ServiceView a = a();
        ServiceView b = f.create("b");
        ServiceView c = f.create("c");
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id()), version(a));
        f.admins.archive(f.orgA, f.admin, b.id());
        f.events.clear();
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id(), c.id()), version(a));
        ServiceDependenciesChanged e = f.events.of(ServiceDependenciesChanged.class).get(0);
        assertThat(e.added()).containsExactly(c.id());
        assertThat(e.removed()).isEmpty();
    }

    @Test
    void identicalSetIsANoOpAndStaleVersionConflicts() {
        ServiceView a = a();
        ServiceView b = f.create("b");
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id()), version(a));
        long v = version(a);
        f.events.clear();
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id()), v);
        assertThat(f.events.all()).isEmpty();
        assertThat(version(a)).isEqualTo(v);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(), v - 1))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void owningTeamResponderMayEditAndActorIsRecorded() {
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        ServiceView a = a();
        ServiceView other = f.create(f.orgA, "other", "Other", f.teamPlat);
        f.events.clear();
        f.admins.setDependencies(f.orgA, f.responder, a.id(), Set.of(other.id()), version(a));
        assertThat(f.events.of(ServiceDependenciesChanged.class).get(0).actor()).isEqualTo(f.responder);
        assertThat(f.events.of(AuditEvent.class).get(0).actor()).isEqualTo(f.responder);
    }

    @Test
    void responderOutsideTeamWithoutGrantOrAfterRemovalIsForbidden() {
        ServiceView a = a();
        ServiceView b = f.create("b");
        long v = version(a);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.responder, a.id(), Set.of(b.id()), v))
                .isInstanceOf(ForbiddenException.class);
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        f.directory.removeMember(f.orgA, f.teamPay, f.responderUser);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.responder, a.id(), Set.of(b.id()), v))
                .isInstanceOf(ForbiddenException.class);
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        f.access.viewer(f.orgA, f.responder);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.responder, a.id(), Set.of(b.id()), v))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> f.admins.setDependencies(f.orgA, f.viewer, a.id(), Set.of(b.id()), v))
                .isInstanceOf(ForbiddenException.class);
        assertThat(f.reload(a).dependsOn()).isEmpty();
    }

    @Test
    void createWithInitialDependencies() {
        ServiceView b = f.create("b");
        ServiceView a = f.admins.create(f.orgA, f.admin, f.draft("a"), Set.of(b.id()), List.of());
        assertThat(f.reload(a).dependsOn()).containsExactly(b.id());
    }
}
