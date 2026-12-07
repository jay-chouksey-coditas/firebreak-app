package com.firebreak.admin.internal.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.admin.api.events.RetentionPolicyChanged;
import com.firebreak.admin.internal.audit.AuditChain;
import com.firebreak.admin.internal.audit.AuditPurger;
import com.firebreak.admin.internal.audit.AuditQuery;
import com.firebreak.admin.internal.audit.AuditService;
import com.firebreak.admin.internal.audit.AuditStore;
import com.firebreak.admin.internal.audit.Pseudonymiser;
import com.firebreak.admin.internal.audit.PersonalDataVault;
import com.firebreak.admin.internal.kms.LocalKms;
import com.firebreak.admin.support.DatabaseIT;
import com.firebreak.admin.support.MutableClock;
import com.firebreak.admin.support.RecordingPublisher;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class RetentionIT extends DatabaseIT {

    private static final Actor ACTOR = new Actor.SystemActor("test");
    private static final UserId VIEWER = new UserId(UUID.randomUUID());
    private static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    private MutableClock clock;
    private RecordingPublisher events;
    private OrgRepository repo;
    private OrgService orgService;
    private RetentionService retention;
    private OrgSettingsQueryImpl query;
    private AuditStore store;
    private AuditService audit;
    private AuditPurger purger;
    private AuditPurgeJob job;
    private OrgId org;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        events = new RecordingPublisher();
        repo = new OrgRepository(jdbc);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var json = JsonMapper.builder().build();
        orgService = new OrgService(repo, tx, events, clock, json);
        retention = new RetentionService(repo, tx, events, clock, json);
        query = new OrgSettingsQueryImpl(repo);
        store = new AuditStore(jdbc);
        var vault = new PersonalDataVault(jdbc, LocalKms.ephemeral());
        audit = new AuditService(store, new Pseudonymiser(vault, json), tx, clock,
                new StaticListableBeanFactory().getBeanProvider(com.firebreak.admin.api.spi.AuditVisibilityFilter.class));
        purger = new AuditPurger(jdbc, tx, clock, store);
        job = new AuditPurgeJob(repo, purger);
        org = orgService.create("Acme", ACTOR).id();
        events.clear();
    }

    private void makePaid() {
        jdbc.sql("update organisation set plan = ? where id = ?").params(Plan.PAID.name(), org.value()).update();
    }

    private void auditAt(String entityId, Instant occurredAt) {
        audit.append(new AuditEvent(UUID.randomUUID(), org, ACTOR, "Thing", entityId, AuditEvent.Action.CREATED, null,
                "{}", occurredAt));
    }

    private int entries() {
        return store.chain(org).size();
    }

    // --- policy ---

    @Test
    void newOrgDefaultsToIndefiniteIncidentsAnd365AuditDays() {
        assertThat(retention.get(org)).isEqualTo(new RetentionPolicy(null, 365));
        assertThat(query.retention(org)).isEqualTo(new RetentionPolicy(null, 365));
    }

    @Test
    void setIncidentRetentionPublishesEventAndAudit() {
        retention.put(org, ACTOR, 730, 365);
        assertThat(query.retention(org).incidentDataRetentionDays()).isEqualTo(730);
        assertThat(events.of(RetentionPolicyChanged.class)).singleElement().satisfies(e -> {
            assertThat(e.incidentDataRetentionDays()).isEqualTo(730);
            assertThat(e.auditRetentionDays()).isEqualTo(365);
        });
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditEvent.Action.UPDATED);
            assertThat(a.before()).contains("\"incidentDataRetentionDays\":null");
            assertThat(a.after()).contains("\"incidentDataRetentionDays\":730");
        });
    }

    @Test
    void backToIndefinite() {
        retention.put(org, ACTOR, 730, 365);
        events.clear();
        retention.put(org, ACTOR, null, 365);
        assertThat(query.retention(org).incidentDataKeptIndefinitely()).isTrue();
        assertThat(events.of(RetentionPolicyChanged.class)).hasSize(1);
    }

    @Test
    void paidMayKeepAuditLonger() {
        makePaid();
        retention.put(org, ACTOR, null, 730);
        assertThat(query.retention(org).auditRetentionDays()).isEqualTo(730);
    }

    @Test
    void auditBelowOneYearIsRejected() {
        for (int days : new int[] {364, 0, -1}) {
            assertThatThrownBy(() -> retention.put(org, ACTOR, null, days)).isInstanceOf(ValidationException.class);
        }
        assertThat(retention.get(org)).isEqualTo(RetentionPolicy.defaults());
        assertThat(events.all()).isEmpty();
    }

    @Test
    void auditAboveOneYearOnFreeNeedsThePaidPlan() {
        assertThatThrownBy(() -> retention.put(org, ACTOR, null, 366)).isInstanceOfSatisfying(ForbiddenException.class,
                e -> assertThat(e.code()).isEqualTo("PLAN_REQUIRED"));
        assertThat(retention.put(org, ACTOR, null, 365).auditRetentionDays()).isEqualTo(365);
        assertThat(retention.get(org).auditRetentionDays()).isEqualTo(365);
        assertThat(events.all()).isEmpty();
    }

    @Test
    void invalidIncidentRetentionIsRejected() {
        for (int days : new int[] {0, -5}) {
            assertThatThrownBy(() -> retention.put(org, ACTOR, days, 365)).isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void unchangedPutPublishesNothing() {
        retention.put(org, ACTOR, 30, 365);
        events.clear();
        retention.put(org, ACTOR, 30, 365);
        assertThat(events.all()).isEmpty();
    }

    @Test
    void downgradeKeepsTheStoredValueButAppliesOneYearWhileFree() {
        makePaid();
        retention.put(org, ACTOR, null, 730);
        jdbc.sql("update organisation set plan = ? where id = ?").params(Plan.FREE.name(), org.value()).update();
        assertThat(retention.get(org).auditRetentionDays()).isEqualTo(730);
        assertThat(query.retention(org).auditRetentionDays()).isEqualTo(365);
    }

    // --- purge ---

    @Test
    void purgeRemovesOldEntriesKeepsNewOnesAndTheChainStillVerifies() {
        auditAt("old", T0.minus(Duration.ofDays(400)));
        auditAt("new", T0.minus(Duration.ofDays(300)));
        assertThat(job.run()).isEqualTo(1);
        assertThat(store.chain(org)).extracting(e -> e.entityId()).containsExactly("new");
        assertThat(audit.verify(org).valid()).isTrue();
        assertThat(purger.checkpoint(org)).isPresent();
    }

    @Test
    void anEntryExactlyAtTheLimitIsKeptUntilItIsStrictlyOlder() {
        auditAt("edge", T0.minus(Duration.ofDays(365)));
        assertThat(job.run()).isZero();
        assertThat(entries()).isEqualTo(1);
        clock.advance(Duration.ofMillis(1));
        assertThat(job.run()).isEqualTo(1);
    }

    @Test
    void anEntryJustInsideRetentionIsKept() {
        auditAt("recent", T0.minus(Duration.ofDays(364)));
        assertThat(job.run()).isZero();
    }

    @Test
    void defaultPolicyNeverRemovesAnythingYoungerThanOneYear() {
        for (int d : new int[] {0, 30, 200, 364}) {
            auditAt("e" + d, T0.minus(Duration.ofDays(d)));
        }
        assertThat(job.run()).isZero();
        assertThat(entries()).isEqualTo(4);
    }

    @Test
    void repeatedPurgesKeepTheChainVerifiable() {
        auditAt("a", T0.minus(Duration.ofDays(500)));
        auditAt("b", T0.minus(Duration.ofDays(450)));
        auditAt("c", T0.minus(Duration.ofDays(100)));
        job.run();
        assertThat(audit.verify(org).valid()).isTrue();
        clock.advance(Duration.ofDays(300)); // "c" is now 400 days old
        job.run();
        assertThat(entries()).isZero();
        assertThat(audit.verify(org).valid()).isTrue();
        // appending after a full purge continues the chain
        auditAt("d", clock.instant());
        assertThat(audit.verify(org).valid()).isTrue();
        assertThat(store.chain(org)).singleElement().satisfies(e -> assertThat(e.seq()).isEqualTo(3));
    }

    @Test
    void tamperingAfterAPurgeIsStillDetected() {
        auditAt("old", T0.minus(Duration.ofDays(400)));
        auditAt("x", T0.minus(Duration.ofDays(10)));
        auditAt("y", T0.minus(Duration.ofDays(5)));
        job.run();
        jdbc.sql("update audit_entry set after_json = '{\"hacked\":1}' where entity_id = 'y'").update();
        assertThat(audit.verify(org).valid()).isFalse();
    }

    @Test
    void deletingTheFirstRetainedEntryAfterAPurgeIsDetected() {
        auditAt("old", T0.minus(Duration.ofDays(400)));
        auditAt("x", T0.minus(Duration.ofDays(10)));
        auditAt("y", T0.minus(Duration.ofDays(5)));
        job.run();
        jdbc.sql("delete from audit_entry where entity_id = 'x'").update();
        assertThat(audit.verify(org).valid()).isFalse();
    }

    @Test
    void aLateArrivingOldEntryBehindANewerOneStaysUntilTheNewerExpires() {
        auditAt("recent", T0.minus(Duration.ofDays(10)));
        auditAt("late-but-old", T0.minus(Duration.ofDays(400)));
        assertThat(job.run()).isZero();
        assertThat(audit.verify(org).valid()).isTrue();
    }

    @Test
    void purgeNeverTouchesOtherOrganisations() {
        OrgId other = orgService.create("Other", ACTOR).id();
        audit.append(new AuditEvent(UUID.randomUUID(), other, ACTOR, "Thing", "o", AuditEvent.Action.CREATED, null, "{}",
                T0.minus(Duration.ofDays(900))));
        auditAt("mine", T0.minus(Duration.ofDays(400)));
        // only "org" has run through the per-org purge
        assertThat(job.purgeOne(org)).isEqualTo(1);
        assertThat(store.chain(other)).hasSize(1);
    }

    @Test
    void purgeUsesTheOrgsOwnRetention() {
        makePaid();
        retention.put(org, ACTOR, null, 730);
        auditAt("400d", T0.minus(Duration.ofDays(400)));
        assertThat(job.run()).isZero();
        auditAt("800d-late", T0.minus(Duration.ofDays(800)));
        assertThat(job.run()).isZero(); // behind a newer entry
    }

    @Test
    void purgeDoesNotEmitEventsOrDeleteAnythingButAuditEntries() {
        auditAt("old", T0.minus(Duration.ofDays(400)));
        events.clear();
        job.run();
        assertThat(events.all()).isEmpty();
        assertThat(repo.find(org)).isPresent();
        assertThat(audit.page(org, VIEWER, AuditQuery.none(), null, null).items()).isEmpty();
    }

    @Test
    void anOrgWithNoEntriesPurgesNothing() {
        assertThat(job.run()).isZero();
    }

    @Test
    void onlyThePurgerDeletesAuditRows() {
        // the head hash is untouched by purging, so appends keep following the real chain
        auditAt("old", T0.minus(Duration.ofDays(400)));
        String head = jdbc.sql("select last_hash from audit_chain_head where org_id = ?").params(org.value())
                .query(String.class).single();
        job.run();
        assertThat(jdbc.sql("select last_hash from audit_chain_head where org_id = ?").params(org.value())
                .query(String.class).single()).isEqualTo(head).isNotEqualTo(AuditChain.GENESIS);
    }
}
