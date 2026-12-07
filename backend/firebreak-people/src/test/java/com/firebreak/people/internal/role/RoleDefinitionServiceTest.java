package com.firebreak.people.internal.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionChanges;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.testsupport.PeopleFixture;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-ROLEDEF-001..009, 012..014, 020..028, 030..035, 037. */
class RoleDefinitionServiceTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
    }

    private RoleDefinition custom(String name) {
        return f.roles.create(f.w.orgA, new NewRoleDefinition(name, "Talks to key accounts", null));
    }

    private RoleDefinition builtIn(String key) {
        return f.roles.list(f.w.orgA, false).stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
    }

    private List<AuditEvent> audits() {
        return f.events.of(AuditEvent.class);
    }

    @Test
    void newOrgListsFourBuiltIns() {
        f.w.as(f.w.vera);
        List<RoleDefinition> roles = f.roles.list(f.w.orgA, false);
        assertThat(roles).extracting(RoleDefinition::key).containsExactly("IC", "COMMS_LEAD", "SCRIBE", "TECH_LEAD");
        assertThat(roles).allSatisfy(r -> {
            assertThat(r.builtIn()).isTrue();
            assertThat(r.archived()).isFalse();
            assertThat(r.name()).isNotBlank();
            assertThat(r.description()).isNotBlank();
        });
    }

    @Test
    void seedingIsIdempotentAndAuditedOnce() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(f.roles.list(f.w.orgA, false)).hasSize(4);
        }
        assertThat(audits()).hasSize(4).allSatisfy(a -> {
            assertThat(a.action()).isEqualTo(AuditEvent.Action.CREATED);
            assertThat(a.entityType()).isEqualTo("RoleDefinition");
        });
        // ten parallel first reads of a fresh organisation still leave four rows (ROLEDEF-032)
        OrgId fresh = new OrgId(UUID.randomUUID());
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return f.roles.list(fresh, false).size();
            }));
        }
        go.countDown();
        for (Future<Integer> r : results) {
            assertThat(r.get()).isEqualTo(4);
        }
        pool.shutdown();
        assertThat(f.roleRepo.count(fresh)).isEqualTo(4);
        assertThat(audits()).hasSize(8);
    }

    @Test
    void adminCreatesCustomRoleWithSlugKey() {
        f.roles.list(f.w.orgA, false);
        f.events.clear();
        RoleDefinition r = f.roles.create(f.w.orgA, new NewRoleDefinition("Customer Liaison", "Talks to key accounts", null));
        assertThat(r.key()).isEqualTo("customer-liaison");
        assertThat(r.builtIn()).isFalse();
        assertThat(r.archived()).isFalse();
        assertThat(audits()).singleElement().satisfies(a -> {
            assertThat(a.entityType()).isEqualTo("RoleDefinition");
            assertThat(a.action()).isEqualTo(AuditEvent.Action.CREATED);
            assertThat(a.after()).contains("customer-liaison");
        });
        assertThat(f.events.of(IncidentEvent.class)).isEmpty();
    }

    @Test
    void unicodeNameRoundTripsWithValidKey() {
        String name = "Ansprechpartner — 対応 🚒";
        RoleDefinition r = custom(name);
        assertThat(r.name()).isEqualTo(name);
        assertThat(r.key()).isEqualTo("ansprechpartner");
        assertThat(f.roles.list(f.w.orgA, false)).extracting(RoleDefinition::name).contains(name);
        // a name with no letters or digits still gets a unique key
        assertThat(custom("対応").key()).startsWith("role-");
    }

    @Test
    void updateRenamesBuiltInButKeepsKey() {
        RoleDefinition ic = builtIn("IC");
        f.events.clear();
        RoleDefinition updated = f.roles.update(ic.id(), new RoleDefinitionChanges(null, "Incident Lead", "Leads the response", null));
        assertThat(updated.name()).isEqualTo("Incident Lead");
        assertThat(updated.description()).isEqualTo("Leads the response");
        assertThat(updated.key()).isEqualTo("IC");
        assertThat(updated.builtIn()).isTrue();
        assertThat(audits()).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditEvent.Action.UPDATED);
            assertThat(a.before()).contains("Incident Commander");
            assertThat(a.after()).contains("Incident Lead");
        });
    }

    @Test
    void updateCustomRole() {
        RoleDefinition r = custom("Liaison");
        RoleDefinition u = f.roles.update(r.id(), new RoleDefinitionChanges(null, "Account Liaison", null, 9));
        assertThat(u.name()).isEqualTo("Account Liaison");
        assertThat(u.description()).isEqualTo("Talks to key accounts");
        assertThat(u.sortOrder()).isEqualTo(9);
    }

    @Test
    void archiveHidesFromDefaultListAndSecondArchiveIsSilent() {
        RoleDefinition r = custom("Liaison");
        f.roles.archive(r.id());
        assertThat(f.roles.list(f.w.orgA, false)).extracting(RoleDefinition::key).doesNotContain("liaison");
        assertThat(f.roles.list(f.w.orgA, true)).filteredOn(x -> x.key().equals("liaison")).singleElement()
                .satisfies(x -> assertThat(x.archived()).isTrue());
        long before = audits().size();
        f.roles.archive(r.id());
        assertThat(audits()).hasSize((int) before);
    }

    @Test
    void listIsOrderedBySortOrder() {
        RoleDefinition a = f.roles.create(f.w.orgA, new NewRoleDefinition("Third", "", 30));
        RoleDefinition b = f.roles.create(f.w.orgA, new NewRoleDefinition("First", "", 10));
        RoleDefinition c = f.roles.create(f.w.orgA, new NewRoleDefinition("Second", "", 20));
        assertThat(f.roles.list(f.w.orgA, false)).extracting(RoleDefinition::key)
                .containsExactly("IC", "COMMS_LEAD", "SCRIBE", "TECH_LEAD", b.key(), c.key(), a.key());
    }

    @Test
    void builtInCannotBeArchived() {
        RoleDefinition scribe = builtIn("SCRIBE");
        f.events.clear();
        assertThatThrownBy(() -> f.roles.archive(scribe.id())).isInstanceOf(ConflictException.class);
        assertThat(builtIn("SCRIBE").archived()).isFalse();
        assertThat(audits()).isEmpty();
    }

    @Test
    void icKeyCannotChange() {
        RoleDefinition ic = builtIn("IC");
        assertThatThrownBy(() -> f.roles.update(ic.id(), new RoleDefinitionChanges("BOSS", null, null, null)))
                .isInstanceOf(ValidationException.class);
        assertThat(builtIn("IC").key()).isEqualTo("IC");
    }

    @Test
    void duplicateKeyRejected() {
        custom("Liaison");
        assertThatThrownBy(() -> custom("liaison")).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> custom("IC")).isInstanceOf(ConflictException.class);
        assertThat(f.roles.list(f.w.orgA, true)).hasSize(5);
    }

    @Test
    void concurrentCreatesOfTheSameKeyLeaveOne() throws Exception {
        f.roles.list(f.w.orgA, false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger conflict = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            fs.add(pool.submit(() -> {
                go.await();
                try {
                    custom("Liaison");
                    ok.incrementAndGet();
                } catch (ConflictException e) {
                    conflict.incrementAndGet();
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> x : fs) {
            x.get();
        }
        pool.shutdown();
        assertThat(ok.get()).isEqualTo(1);
        assertThat(conflict.get()).isEqualTo(1);
        assertThat(f.roles.list(f.w.orgA, true)).filteredOn(r -> r.key().equals("liaison")).hasSize(1);
    }

    @Test
    void blankAndOversizedNamesAreRejected() {
        assertThatThrownBy(() -> f.roles.create(f.w.orgA, new NewRoleDefinition("  ", "x", null))).isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).details()).anyMatch(d -> d.startsWith("name")));
        assertThatThrownBy(() -> f.roles.create(f.w.orgA, new NewRoleDefinition("x".repeat(10_000), "x", null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.roles.create(f.w.orgA, new NewRoleDefinition("ok", "d".repeat(10_000), null)))
                .isInstanceOf(ValidationException.class);
        assertThat(audits().stream().filter(a -> a.action() == AuditEvent.Action.CREATED && !a.after().contains("\"builtIn\":true"))).isEmpty();
    }

    @Test
    void crossOrgAndUnknownRolesAreNotFound() {
        f.w.as(f.w.orgB, f.w.alice);
        RoleDefinition other = f.roles.create(f.w.orgB, new NewRoleDefinition("Liaison", "", null));
        f.w.as(f.w.alice);
        assertThatThrownBy(() -> f.roles.update(other.id(), new RoleDefinitionChanges(null, "Hacked", null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.roles.archive(other.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.roles.update(new RoleDefinitionId(UUID.randomUUID()), new RoleDefinitionChanges(null, "x", null, null)))
                .isInstanceOf(NotFoundException.class);
        f.w.as(f.w.orgB, f.w.alice);
        assertThat(f.roles.list(f.w.orgB, false)).filteredOn(r -> r.key().equals("liaison")).extracting(RoleDefinition::name)
                .containsExactly("Liaison");
    }

    @Test
    void onlyAdminMayWrite() {
        RoleDefinition r = custom("Liaison");
        f.events.clear();
        f.w.as(f.w.bob);
        assertThatThrownBy(() -> custom("Another")).isInstanceOf(ForbiddenException.class);
        f.w.as(f.w.vera);
        assertThatThrownBy(() -> f.roles.update(r.id(), new RoleDefinitionChanges(null, "x", null, null))).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> f.roles.archive(r.id())).isInstanceOf(ForbiddenException.class);
        assertThat(audits()).isEmpty();
        assertThat(f.roles.list(f.w.orgA, false)).hasSize(5);
    }

    @Test
    void sameCustomKeyInTwoOrgsAndBuiltInRenamedToCustomName() {
        custom("Liaison");
        f.w.as(f.w.orgB, f.w.alice);
        assertThat(f.roles.create(f.w.orgB, new NewRoleDefinition("Liaison", "", null)).key()).isEqualTo("liaison");
        f.w.as(f.w.alice);
        // uniqueness is on the key, not the name
        RoleDefinition scribe = builtIn("SCRIBE");
        assertThat(f.roles.update(scribe.id(), new RoleDefinitionChanges(null, "Liaison", null, null)).name()).isEqualTo("Liaison");
    }

    @Test
    void roleDefinitionDoesNotCarryChecklistReference() {
        assertThat(RoleDefinition.class.getRecordComponents()).extracting(c -> c.getName().toLowerCase())
                .noneMatch(n -> n.contains("checklist"));
    }

    @Test
    void roleChangesPublishAuditOnly() {
        f.roles.list(f.w.orgA, false);
        f.events.clear();
        RoleDefinition r = custom("Liaison");
        f.roles.update(r.id(), new RoleDefinitionChanges(null, "Liaison 2", null, null));
        f.roles.archive(r.id());
        assertThat(f.events.all()).hasSize(3).allMatch(e -> e instanceof AuditEvent);
    }
}
