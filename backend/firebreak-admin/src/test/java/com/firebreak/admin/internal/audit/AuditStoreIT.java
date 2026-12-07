package com.firebreak.admin.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.spi.AuditEntryRef;
import com.firebreak.admin.api.spi.AuditVisibilityFilter;
import com.firebreak.admin.internal.kms.LocalKms;
import com.firebreak.admin.support.DatabaseIT;
import com.firebreak.admin.support.MutableClock;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class AuditStoreIT extends DatabaseIT {

    private static final OrgId ORG_A = new OrgId(UUID.randomUUID());
    private static final OrgId ORG_B = new OrgId(UUID.randomUUID());
    private static final UserId ADMIN = new UserId(UUID.randomUUID());
    private static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private MutableClock clock;
    private AuditStore store;
    private AuditService service;
    private final StaticListableBeanFactory beans = new StaticListableBeanFactory();

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        store = new AuditStore(jdbc);
        var vault = new PersonalDataVault(jdbc, LocalKms.ephemeral());
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service = new AuditService(store, new Pseudonymiser(vault, JSON), tx, clock,
                beans.getBeanProvider(AuditVisibilityFilter.class));
    }

    private static AuditEvent event(OrgId org, Actor actor, String type, String id, AuditEvent.Action a, String before,
            String after, Instant occurredAt) {
        return new AuditEvent(UUID.randomUUID(), org, actor, type, id, a, before, after, occurredAt);
    }

    private AuditEvent simple(OrgId org, int i) {
        return event(org, new Actor.SystemActor("test"), "Incident", "inc-" + i, AuditEvent.Action.UPDATED,
                "{\"n\":" + i + "}", "{\"n\":" + (i + 1) + "}", T0.plusSeconds(i));
    }

    private static AuditQuery q(String type, String id, String actor, AuditEvent.Action action, Instant from, Instant to) {
        return new AuditQuery(type, id, actor, action, from, to);
    }

    @Test
    void anotherModulesAuditEventIsStoredWithEveryField() {
        var e = event(ORG_A, new Actor.UserActor(ADMIN), "Incident", "inc-1", AuditEvent.Action.UPDATED,
                "{\"title\":\"a\"}", "{\"title\":\"b\"}", T0);
        assertThat(service.append(e)).isTrue();
        var page = service.page(ORG_A, ADMIN, AuditQuery.none(), null, null);
        assertThat(page.items()).hasSize(1);
        var v = page.items().get(0);
        assertThat(v.actor()).isEqualTo(new Actor.UserActor(ADMIN));
        assertThat(v.entityType()).isEqualTo("Incident");
        assertThat(v.entityId()).isEqualTo("inc-1");
        assertThat(v.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(v.before()).isEqualTo("{\"title\":\"a\"}");
        assertThat(v.after()).isEqualTo("{\"title\":\"b\"}");
        assertThat(v.occurredAt()).isEqualTo(T0);
        assertThat(v.recordedAt()).isEqualTo(T0);
        assertThat(v.prevHash()).isEqualTo(AuditChain.GENESIS);
        assertThat(v.hash()).hasSize(64);
    }

    @Test
    void redeliveredEventIsStoredOnce() {
        var e = simple(ORG_A, 1);
        assertThat(service.append(e)).isTrue();
        assertThat(service.append(e)).isFalse();
        assertThat(store.chain(ORG_A)).hasSize(1);
    }

    @Test
    void sameEventIdInAnotherOrgIsNotADuplicate() {
        var e = simple(ORG_A, 1);
        service.append(e);
        assertThat(service.append(new AuditEvent(e.eventId(), ORG_B, e.actor(), e.entityType(), e.entityId(), e.action(),
                e.before(), e.after(), e.occurredAt()))).isTrue();
    }

    @Test
    void hashChainVerifiesAndChainsArePerOrganisation() {
        for (int i = 0; i < 30; i++) {
            service.append(simple(ORG_A, i));
            if (i % 3 == 0) {
                service.append(simple(ORG_B, i));
            }
        }
        assertThat(service.verify(ORG_A).valid()).isTrue();
        assertThat(service.verify(ORG_B).valid()).isTrue();
        assertThat(store.chain(ORG_A)).hasSize(30);
        assertThat(store.chain(ORG_B)).hasSize(10);
        assertThat(store.chain(ORG_B).get(0).prevHash()).isEqualTo(AuditChain.GENESIS);
    }

    @Test
    void tamperingByASuperuserIsDetected() {
        for (int i = 0; i < 10; i++) {
            service.append(simple(ORG_A, i));
        }
        jdbc.sql("update audit_entry set after_json = '{\"n\":999}' where org_id = ? and seq = 4")
                .params(ORG_A.value()).update();
        var result = service.verify(ORG_A);
        assertThat(result.valid()).isFalse();
        assertThat(result.firstInvalidSeq()).isEqualTo(4);
    }

    @Test
    void outOfOrderDeliveryChainsInArrivalOrderAndListsByOccurredAt() {
        service.append(simple(ORG_A, 5));
        clock.advance(Duration.ofSeconds(1));
        service.append(simple(ORG_A, 1)); // happened earlier, arrives later
        var chain = store.chain(ORG_A);
        assertThat(chain.get(0).entityId()).isEqualTo("inc-5");
        assertThat(chain.get(1).entityId()).isEqualTo("inc-1");
        assertThat(service.verify(ORG_A).valid()).isTrue();
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items())
                .extracting(AuditEntryView::entityId).containsExactly("inc-5", "inc-1");
    }

    @Test
    void fiftyConcurrentAppendsKeepOneLinearChain() throws Exception {
        int n = 50;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int idx = i;
            results.add(pool.submit(() -> {
                start.await();
                return service.append(simple(ORG_A, idx));
            }));
        }
        start.countDown();
        for (Future<Boolean> f : results) {
            assertThat(f.get()).isTrue();
        }
        pool.shutdown();
        var chain = store.chain(ORG_A);
        assertThat(chain).hasSize(n);
        assertThat(chain.stream().map(AuditEntry::seq)).doesNotHaveDuplicates();
        assertThat(service.verify(ORG_A).valid()).isTrue();
    }

    @Test
    void concurrentRedeliveryOfTheSameEventIsStoredOnce() throws Exception {
        var e = simple(ORG_A, 1);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            results.add(pool.submit(() -> service.append(e)));
        }
        long stored = 0;
        for (Future<Boolean> f : results) {
            stored += f.get() ? 1 : 0;
        }
        pool.shutdown();
        assertThat(stored).isEqualTo(1);
        assertThat(store.chain(ORG_A)).hasSize(1);
    }

    @Test
    void personalFieldsOfUsersAreStoredAsTokensButShownInFull() {
        UserId subject = new UserId(UUID.randomUUID());
        String before = "{\"name\":\"Alice Example\",\"email\":\"alice@example.com\",\"orgRole\":\"VIEWER\"}";
        String after = "{\"name\":\"Alice Smith\",\"email\":\"alice@example.com\",\"orgRole\":\"RESPONDER\"}";
        service.append(event(ORG_A, new Actor.UserActor(ADMIN), "User", subject.value().toString(),
                AuditEvent.Action.UPDATED, before, after, T0));
        String raw = jdbc.sql("select before_json || after_json from audit_entry").query(String.class).single();
        assertThat(raw).doesNotContain("Alice", "alice@example.com");
        var view = service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items().get(0);
        assertThat(JSON.readTree(view.before())).isEqualTo(JSON.readTree(before));
        assertThat(JSON.readTree(view.after())).isEqualTo(JSON.readTree(after));
        assertThat(service.verify(ORG_A).valid()).isTrue();
    }

    @Test
    void anonymisingAUserKeepsTheChainValidAndHidesTheData() {
        UserId subject = new UserId(UUID.randomUUID());
        service.append(event(ORG_A, new Actor.UserActor(ADMIN), "User", subject.value().toString(),
                AuditEvent.Action.CREATED, null, "{\"name\":\"Alice\",\"email\":\"alice@example.com\"}", T0));
        new PersonalDataVault(jdbc, LocalKms.ephemeral()).deleteAllFor(ORG_A, subject);
        assertThat(service.verify(ORG_A).valid()).isTrue();
        var view = service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items().get(0);
        assertThat(view.after()).doesNotContain("Alice").contains(Pseudonymiser.REMOVED);
    }

    @Test
    void aUserEventWithoutAUserIdIsRejected() {
        assertThatThrownBy(() -> service.append(event(ORG_A, new Actor.SystemActor("s"), "User", "not-a-uuid",
                AuditEvent.Action.CREATED, null, "{\"name\":\"x\"}", T0))).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.chain(ORG_A)).isEmpty();
    }

    @Test
    void restrictedEntriesAreHiddenByTheFilterAndShownWithoutOne() {
        service.append(simple(ORG_A, 1));
        service.append(simple(ORG_A, 2));
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items()).hasSize(2);
        beans.addBean("filter", (AuditVisibilityFilter) (org, viewer, ref) -> !ref.entityId().equals("inc-1"));
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items())
                .extracting(AuditEntryView::entityId).containsExactly("inc-2");
    }

    @Test
    void theFilterReceivesTheEntityAndTheViewer() {
        service.append(simple(ORG_A, 1));
        List<AuditEntryRef> seen = new ArrayList<>();
        Set<UserId> viewers = new HashSet<>();
        beans.addBean("filter", (AuditVisibilityFilter) (org, viewer, ref) -> {
            seen.add(ref);
            viewers.add(viewer);
            return true;
        });
        service.page(ORG_A, ADMIN, AuditQuery.none(), null, null);
        assertThat(seen).extracting(AuditEntryRef::entityId).containsExactly("inc-1");
        assertThat(viewers).containsExactly(ADMIN);
    }

    @Test
    void aHeavilyFilteredPageStillFillsFromLaterEntries() {
        for (int i = 0; i < 40; i++) {
            service.append(simple(ORG_A, i));
        }
        beans.addBean("filter", (AuditVisibilityFilter) (org, viewer, ref) -> {
            int n = Integer.parseInt(ref.entityId().substring(4));
            return n % 10 == 0; // only 4 of 40 visible
        });
        var page = service.page(ORG_A, ADMIN, AuditQuery.none(), null, 3);
        assertThat(page.items()).hasSize(3);
        assertThat(page.nextCursor()).isNotNull();
        var rest = service.page(ORG_A, ADMIN, AuditQuery.none(), page.nextCursor(), 3);
        assertThat(rest.items()).hasSize(1);
        assertThat(rest.nextCursor()).isNull();
    }

    @Test
    void organisationsAreIsolated() {
        service.append(simple(ORG_A, 1));
        assertThat(service.page(ORG_B, ADMIN, q("Incident", "inc-1", null, null, null, null), null, null).items()).isEmpty();
    }

    @Test
    void filtersSelectOnlyMatchingEntries() {
        var user = new Actor.UserActor(ADMIN);
        service.append(event(ORG_A, user, "Incident", "i1", AuditEvent.Action.CREATED, null, "{}", T0));
        service.append(event(ORG_A, new Actor.SystemActor("job"), "Incident", "i1", AuditEvent.Action.UPDATED, "{}", "{}", T0.plusSeconds(10)));
        service.append(event(ORG_A, user, "Team", "t1", AuditEvent.Action.DELETED, "{}", null, T0.plusSeconds(20)));
        assertThat(count(q("Incident", null, null, null, null, null))).isEqualTo(2);
        assertThat(count(q(null, "t1", null, null, null, null))).isEqualTo(1);
        assertThat(count(q(null, null, ADMIN.value().toString(), null, null, null))).isEqualTo(2);
        assertThat(count(q(null, null, "job", null, null, null))).isEqualTo(1);
        assertThat(count(q(null, null, null, AuditEvent.Action.DELETED, null, null))).isEqualTo(1);
        assertThat(count(q("Incident", "i1", null, AuditEvent.Action.UPDATED, null, null))).isEqualTo(1);
        assertThat(count(q("Nothing", null, null, null, null, null))).isZero();
    }

    private int count(AuditQuery query) {
        return service.page(ORG_A, ADMIN, query, null, null).items().size();
    }

    @Test
    void fromAndToAreInclusive() {
        service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "a", AuditEvent.Action.CREATED, null, "{}", T0));
        service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "b", AuditEvent.Action.CREATED, null, "{}", T0.plusSeconds(60)));
        service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "c", AuditEvent.Action.CREATED, null, "{}", T0.plusSeconds(120)));
        var items = service.page(ORG_A, ADMIN, q(null, null, null, null, T0, T0.plusSeconds(60)), null, null).items();
        assertThat(items).extracting(AuditEntryView::entityId).containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void invalidFiltersAreRejected() {
        assertThatThrownBy(() -> q(null, null, null, null, T0.plusSeconds(1), T0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.page(ORG_A, ADMIN, AuditQuery.none(), "garbage", null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.page(ORG_A, ADMIN, AuditQuery.none(), null, 0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.page(ORG_A, ADMIN, AuditQuery.none(), null, 201)).isInstanceOf(ValidationException.class);
    }

    @Test
    void emptyResultIsAnEmptyList() {
        var page = service.page(ORG_A, ADMIN, AuditQuery.none(), null, null);
        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void paginationIsStableWhenNewEntriesArriveBetweenPages() {
        for (int i = 0; i < 10; i++) {
            service.append(simple(ORG_A, i));
        }
        var first = service.page(ORG_A, ADMIN, AuditQuery.none(), null, 4);
        assertThat(first.items()).hasSize(4);
        // newest entries arrive while the reader is paging
        for (int i = 100; i < 105; i++) {
            service.append(simple(ORG_A, i));
        }
        var second = service.page(ORG_A, ADMIN, AuditQuery.none(), first.nextCursor(), 4);
        var third = service.page(ORG_A, ADMIN, AuditQuery.none(), second.nextCursor(), 4);
        List<String> seen = new ArrayList<>();
        first.items().forEach(v -> seen.add(v.entityId()));
        second.items().forEach(v -> seen.add(v.entityId()));
        third.items().forEach(v -> seen.add(v.entityId()));
        assertThat(seen).hasSize(10).doesNotHaveDuplicates()
                .containsExactly("inc-9", "inc-8", "inc-7", "inc-6", "inc-5", "inc-4", "inc-3", "inc-2", "inc-1", "inc-0");
    }

    @Test
    void entriesWithTheSameOccurredAtPageWithoutSkippingOrRepeating() {
        for (int i = 0; i < 9; i++) {
            service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "e" + i, AuditEvent.Action.CREATED, null, "{}", T0));
        }
        Set<String> seen = new HashSet<>();
        String cursor = null;
        int pages = 0;
        do {
            var page = service.page(ORG_A, ADMIN, AuditQuery.none(), cursor, 2);
            page.items().forEach(v -> assertThat(seen.add(v.entityId())).isTrue());
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null);
        assertThat(seen).hasSize(9);
        assertThat(pages).isEqualTo(5);
    }

    @Test
    void aOneMegabytePayloadIsStoredIntact() {
        String big = "{\"v\":\"" + "x".repeat(1_000_000) + "\"}";
        service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "big", AuditEvent.Action.CREATED, null, big, T0));
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items().get(0).after()).isEqualTo(big);
        assertThat(service.verify(ORG_A).valid()).isTrue();
    }

    @Test
    void everyActorTypeRoundTrips() {
        service.append(event(ORG_A, new Actor.UserActor(ADMIN), "T", "1", AuditEvent.Action.CREATED, null, "{}", T0));
        service.append(event(ORG_A, new Actor.SystemActor("retention-job"), "T", "2", AuditEvent.Action.CREATED, null, "{}", T0.plusSeconds(1)));
        service.append(event(ORG_A, new Actor.IntegrationActor("api-key:abc"), "T", "3", AuditEvent.Action.CREATED, null, "{}", T0.plusSeconds(2)));
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items()).extracting(AuditEntryView::actor)
                .containsExactly(new Actor.IntegrationActor("api-key:abc"), new Actor.SystemActor("retention-job"),
                        new Actor.UserActor(ADMIN));
    }

    @Test
    void nanosecondTimestampsSurviveTheDatabaseRoundTripAndStillVerify() {
        Instant nanos = Instant.parse("2026-12-03T10:15:30.123456789Z");
        service.append(event(ORG_A, new Actor.SystemActor("s"), "T", "1", AuditEvent.Action.CREATED, null, "{}", nanos));
        assertThat(service.verify(ORG_A).valid()).isTrue();
        assertThat(service.page(ORG_A, ADMIN, AuditQuery.none(), null, null).items().get(0).occurredAt())
                .isEqualTo(Instant.parse("2026-12-03T10:15:30.123456Z"));
    }

    @Test
    void auditIsNeverAWriteSurfaceForUpdatesOrDeletes() {
        // There is no update or delete path in the store or service (AUD-010); the only mutators are append-style.
        var names = new HashSet<String>();
        for (var m : AuditStore.class.getDeclaredMethods()) {
            names.add(m.getName());
        }
        for (var m : AuditService.class.getDeclaredMethods()) {
            names.add(m.getName());
        }
        assertThat(names).noneMatch(n -> n.startsWith("delete") || n.startsWith("remove") || n.startsWith("update")
                || n.startsWith("purge"));
    }
}
