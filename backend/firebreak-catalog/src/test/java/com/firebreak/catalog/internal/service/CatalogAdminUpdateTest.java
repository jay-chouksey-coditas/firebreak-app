package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.ServiceId;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** TC-CAT-UPD-001..006/020/023..026/040..046, AUTH-023/024, AMR-003/009, EVT-003/012. */
class CatalogAdminUpdateTest {

    private final CatalogFixture f = new CatalogFixture();

    private ServiceDraft withName(ServiceView v, String name) {
        return new ServiceDraft(v.key(), name, v.owningTeamId(), v.tier(), v.onCallRef(), v.alertMatchRules());
    }

    @Test
    void updateChangesFieldsBumpsVersionAndPublishes() {
        ServiceView v = f.create("a");
        f.events.clear();
        f.clock.advance(Duration.ofMinutes(5));
        ServiceView u = f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("a", "New Name", f.teamPay, Tier.TIER_1,
                new OnCallReference(OnCallTool.OPSGENIE, "OG1", null), List.of()), v.version());

        assertThat(u.version()).isEqualTo(v.version() + 1);
        assertThat(u.createdAt()).isEqualTo(v.createdAt());
        assertThat(u.updatedAt()).isEqualTo(CatalogFixture.T0.plus(Duration.ofMinutes(5)));
        ServiceUpdated e = f.events.of(ServiceUpdated.class).get(0);
        assertThat(e.changedFields()).containsExactlyInAnyOrder("name", "tier", "onCallRef");
        assertThat(e.actor()).isEqualTo(f.admin);
        AuditEvent a = f.events.of(AuditEvent.class).get(0);
        assertThat(a.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(a.before()).contains("\"name\":\"Service a\"");
        assertThat(a.after()).contains("\"name\":\"New Name\"");
    }

    @Test
    void keyInUpdateIsIgnored() {
        ServiceView v = f.create("a");
        f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("new-key", "Other", f.teamPay, null, null, List.of()), v.version());
        assertThat(f.catalog.findByKey(f.orgA, "new-key")).isEmpty();
        assertThat(f.catalog.find(f.orgA, v.id()).orElseThrow().key()).isEqualTo("a");
    }

    @Test
    void tierOnlyChangeNamesOnlyTier() {
        ServiceView v = f.create("a");
        f.events.clear();
        f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("a", v.name(), f.teamPay, Tier.TIER_3, null, List.of()), v.version());
        assertThat(f.events.of(ServiceUpdated.class).get(0).changedFields()).containsExactly("tier");
    }

    @Test
    void alertRuleChangeIsReportedAndRulesReplaced() {
        ServiceView v = f.create("a");
        f.events.clear();
        ServiceView u = f.admins.update(f.orgA, f.admin, v.id(),
                new ServiceDraft("a", v.name(), f.teamPay, null, null, List.of(new AlertMatchRule("service", "a"))), v.version());
        assertThat(f.events.of(ServiceUpdated.class).get(0).changedFields()).containsExactly("alertMatchRules");
        assertThat(u.alertMatchRules()).containsExactly(new AlertMatchRule("service", "a"));
    }

    @Test
    void clearingTierAndOnCallWorks() {
        ServiceView v = f.admins.create(f.orgA, f.admin, new ServiceDraft("a", "A", f.teamPay, Tier.TIER_1, f.pagerDuty("X"), List.of()));
        ServiceView u = f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("a", "A", f.teamPay, null, null, List.of()), v.version());
        assertThat(u.tier()).isNull();
        assertThat(u.onCallRef()).isNull();
    }

    @Test
    void reassigningTeamIsVisibleInFindByOwningTeam() {
        ServiceView v = f.create("a");
        f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("a", v.name(), f.teamPlat, null, null, List.of()), v.version());
        assertThat(f.catalog.findByOwningTeam(f.orgA, f.teamPlat)).hasSize(1);
        assertThat(f.catalog.findByOwningTeam(f.orgA, f.teamPay)).isEmpty();
    }

    @Test
    void renameChecksUniquenessButCaseOnlySelfRenameIsFine() {
        ServiceView a = f.create(f.orgA, "a", "Alpha", f.teamPay);
        f.create(f.orgA, "b", "Beta", f.teamPay);
        ServiceView renamed = f.admins.update(f.orgA, f.admin, a.id(), withName(a, "ALPHA"), a.version());
        assertThat(renamed.name()).isEqualTo("ALPHA");
        assertThatThrownBy(() -> f.admins.update(f.orgA, f.admin, a.id(), withName(renamed, "bEtA"), renamed.version()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void staleVersionIsConflictAndChangesNothing() {
        ServiceView v = f.create("a");
        f.admins.update(f.orgA, f.admin, v.id(), withName(v, "One"), v.version());
        f.events.clear();
        assertThatThrownBy(() -> f.admins.update(f.orgA, f.admin, v.id(), withName(v, "Two"), v.version()))
                .isInstanceOf(ConflictException.class);
        assertThat(f.catalog.find(f.orgA, v.id()).orElseThrow().name()).isEqualTo("One");
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void unknownAndOtherOrgIdsAreNotFound() {
        ServiceView v = f.create("a");
        assertThatThrownBy(() -> f.admins.update(f.orgA, f.admin, new ServiceId(UUID.randomUUID()), withName(v, "X"), 0))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.admins.update(f.orgB, f.admin, v.id(), withName(v, "X"), 0)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void identicalDraftIsANoOp() {
        ServiceView v = f.create("a");
        f.events.clear();
        ServiceView same = f.admins.update(f.orgA, f.admin, v.id(), withName(v, v.name()), v.version());
        assertThat(same.version()).isEqualTo(v.version());
        assertThat(f.events.all()).isEmpty();
        assertThat(f.catalog.find(f.orgA, v.id()).orElseThrow().version()).isEqualTo(v.version());
    }

    @Test
    void archivedServiceCannotBeUpdated() {
        ServiceView v = f.create("a");
        f.admins.archive(f.orgA, f.admin, v.id());
        ServiceView archived = f.reload(v);
        assertThatThrownBy(() -> f.admins.update(f.orgA, f.admin, v.id(), withName(v, "X"), archived.version()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void ownerMissingClearedWhenTeamReassignedAndBlockedOtherwise() {
        ServiceView v = f.create("a");
        f.directory.archiveTeam(f.orgA, f.teamPay);
        f.owners.flag(f.orgA, f.teamPay);
        ServiceView flagged = f.reload(v);
        assertThat(flagged.ownerMissing()).isTrue();
        assertThat(flagged.owningTeamId()).isEqualTo(f.teamPay);

        assertThatThrownBy(() -> f.admins.update(f.orgA, f.admin, v.id(), withName(flagged, "Renamed"), flagged.version()))
                .isInstanceOf(ValidationException.class);
        // saving it unchanged is not blocked by the stale team
        assertThat(f.admins.update(f.orgA, f.admin, v.id(), withName(flagged, flagged.name()), flagged.version()).version())
                .isEqualTo(flagged.version());

        f.events.clear();
        ServiceView fixed = f.admins.update(f.orgA, f.admin, v.id(),
                new ServiceDraft("a", flagged.name(), f.teamPlat, null, null, List.of()), flagged.version());
        assertThat(fixed.ownerMissing()).isFalse();
        assertThat(f.events.of(ServiceUpdated.class).get(0).changedFields()).containsExactlyInAnyOrder("owningTeamId", "ownerMissing");
    }

    @Test
    void parallelUpdatesOnOneVersionHaveOneWinner() throws Exception {
        ServiceView v = f.create("a");
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        Thread[] ts = new Thread[4];
        for (int i = 0; i < ts.length; i++) {
            String name = "N" + i;
            ts[i] = new Thread(() -> {
                try {
                    go.await();
                    f.admins.update(f.orgA, f.admin, v.id(), withName(v, name), v.version());
                    ok.incrementAndGet();
                } catch (ConflictException e) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            ts[i].start();
        }
        go.countDown();
        for (Thread t : ts) {
            t.join();
        }
        assertThat(ok.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(3);
    }

    @Test
    void owningTeamResponderCannotUpdateAnything() {
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        ServiceView v = f.create("a");
        ServiceDraft[] drafts = {withName(v, "Other"),
                new ServiceDraft("a", v.name(), f.teamPlat, null, null, List.of()),
                new ServiceDraft("a", v.name(), f.teamPay, Tier.TIER_1, null, List.of()),
                new ServiceDraft("a", v.name(), f.teamPay, null, f.pagerDuty("x"), List.of()),
                new ServiceDraft("a", v.name(), f.teamPay, null, null, List.of(new AlertMatchRule("k", "v")))};
        f.events.clear();
        for (ServiceDraft d : drafts) {
            assertThatThrownBy(() -> f.admins.update(f.orgA, f.responder, v.id(), d, v.version())).isInstanceOf(ForbiddenException.class);
        }
        assertThat(f.events.all()).isEmpty();
        assertThat(Set.of(f.reload(v).version())).containsExactly(v.version());
    }
}
