package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.catalog.api.events.ServiceCreated;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** TC-CAT-SVC-001/002/004/006/009/012/020..025/029/030/040/041/044/045/046, AUTH-001/005/020..023/046, AUD-001/007, EVT-001/002. */
class CatalogAdminCreateTest {

    private final CatalogFixture f = new CatalogFixture();

    @Test
    void adminCreatesServiceAndPublishesEventAndAudit() {
        ServiceView v = f.admins.create(f.orgA, f.admin, f.draft("checkout-api", "Checkout API", f.teamPay));

        assertThat(v.status()).isEqualTo(ServiceStatus.ACTIVE);
        assertThat(v.ownerMissing()).isFalse();
        assertThat(v.tier()).isNull();
        assertThat(v.onCallRef()).isNull();
        assertThat(v.version()).isZero();
        assertThat(v.createdAt()).isEqualTo(CatalogFixture.T0).isEqualTo(v.updatedAt());
        assertThat(v.orgId()).isEqualTo(f.orgA);
        assertThat(f.catalog.find(f.orgA, v.id())).contains(v);

        List<ServiceCreated> created = f.events.of(ServiceCreated.class);
        assertThat(created).hasSize(1);
        assertThat(created.get(0).serviceId()).isEqualTo(v.id());
        assertThat(created.get(0).key()).isEqualTo("checkout-api");
        assertThat(created.get(0).tier()).isNull();
        assertThat(created.get(0).actor()).isEqualTo(f.admin);
        assertThat(created.get(0).orgId()).isEqualTo(f.orgA);

        List<AuditEvent> audits = f.events.of(AuditEvent.class);
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).entityType()).isEqualTo("Service");
        assertThat(audits.get(0).action()).isEqualTo(AuditEvent.Action.CREATED);
        assertThat(audits.get(0).before()).isNull();
        assertThat(audits.get(0).after()).contains("checkout-api");
        assertThat(audits.get(0).entityId()).isEqualTo(v.id().value().toString());
    }

    @Test
    void createStoresTierOnCallAndRules() {
        ServiceView v = f.admins.create(f.orgA, f.admin, new ServiceDraft("a", "A", f.teamPay, Tier.TIER_2,
                new OnCallReference(OnCallTool.PAGERDUTY, "PX1", "PY1"), List.of(new AlertMatchRule("service", "a"))));
        assertThat(v.tier()).isEqualTo(Tier.TIER_2);
        assertThat(v.onCallRef()).isEqualTo(new OnCallReference(OnCallTool.PAGERDUTY, "PX1", "PY1"));
        assertThat(v.alertMatchRules()).containsExactly(new AlertMatchRule("service", "a"));
    }

    @Test
    void owningTeamMustExistInThisOrgAndBeActive() {
        TeamId otherOrgTeam = f.directory.addTeam(f.orgB, "other");
        TeamId archived = f.directory.addTeam(f.orgA, "old");
        f.directory.archiveTeam(f.orgA, archived);
        for (TeamId bad : new TeamId[] {null, otherOrgTeam, archived, new TeamId(UUID.randomUUID())}) {
            assertThatThrownBy(() -> f.admins.create(f.orgA, f.admin, f.draft("x", "X", bad)))
                    .isInstanceOf(ValidationException.class);
        }
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void duplicateKeyOrNameIsConflictAndAnotherOrgIsFine() {
        f.create(f.orgA, "checkout-api", "Checkout API", f.teamPay);
        f.events.clear();
        for (String[] kn : new String[][] {{"checkout-api", "Different"}, {"other", "Checkout API"}, {"other", "checkout api"},
                {"other", "  Checkout API "}}) {
            assertThatThrownBy(() -> f.create(f.orgA, kn[0], kn[1], f.teamPay)).isInstanceOf(ConflictException.class);
        }
        assertThat(f.events.all()).isEmpty();

        TeamId teamB = f.directory.addTeam(f.orgB, "payments");
        assertThat(f.create(f.orgB, "checkout-api", "Checkout API", teamB)).isNotNull();
    }

    @Test
    void nameIsStoredStripped() {
        assertThat(f.create(f.orgA, "a", "  Checkout API ", f.teamPay).name()).isEqualTo("Checkout API");
    }

    @Test
    void unicodeFoldingFollowsRootLocale() {
        f.create(f.orgA, "a", "Straße", f.teamPay);
        // Locale.ROOT lower-casing keeps the sharp s, so STRASSE is a different name; documented outcome.
        assertThat(f.create(f.orgA, "b", "STRASSE", f.teamPay)).isNotNull();
        f.create(f.orgA, "c", "İstanbul", f.teamPay);
        assertThat(f.create(f.orgA, "d", "istanbul", f.teamPay)).isNotNull();
    }

    @Test
    void archivedServiceKeyStaysTakenButNameCanBeReused() {
        ServiceView a = f.create(f.orgA, "a", "Name A", f.teamPay);
        f.admins.archive(f.orgA, f.admin, a.id());
        assertThatThrownBy(() -> f.create(f.orgA, "a", "Other", f.teamPay)).isInstanceOf(ConflictException.class);
        assertThat(f.create(f.orgA, "b", "Name A", f.teamPay)).isNotNull();
    }

    @Test
    void onlyAdminsMayCreate() {
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        for (var actor : List.of(f.viewer, f.responder)) {
            assertThatThrownBy(() -> f.admins.create(f.orgA, actor, f.draft("x"))).isInstanceOf(ForbiddenException.class);
        }
        f.access.revoke(f.orgA, f.admin);
        assertThatThrownBy(() -> f.admins.create(f.orgA, f.admin, f.draft("x"))).isInstanceOf(ForbiddenException.class);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void adminOfAnotherOrgCannotWriteHere() {
        var stranger = new com.firebreak.common.Actor.UserActor(new com.firebreak.common.UserId(UUID.randomUUID()));
        f.access.admin(f.orgB, stranger);
        assertThatThrownBy(() -> f.admins.create(f.orgA, stranger, f.draft("x"))).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void invalidDraftsPublishNothing() {
        assertThatThrownBy(() -> f.admins.create(f.orgA, f.admin, f.draft("Bad Key", "N", f.teamPay)))
                .isInstanceOf(ValidationException.class);
        assertThat(f.events.all()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "Bad Key")).isEmpty();
    }

    @Test
    void concurrentCreatesOfOneKeyHaveOneWinner() throws Exception {
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        Thread[] ts = new Thread[4];
        for (int i = 0; i < ts.length; i++) {
            String name = "Name " + i;
            ts[i] = new Thread(() -> {
                try {
                    go.await();
                    f.admins.create(f.orgA, f.admin, f.draft("same", name, f.teamPay));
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
}
