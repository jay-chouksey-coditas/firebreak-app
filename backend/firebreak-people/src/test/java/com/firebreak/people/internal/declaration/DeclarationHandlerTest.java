package com.firebreak.people.internal.declaration;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.RoleAssignmentKind;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.api.events.PageTriggered;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.RoleAssigned;
import com.firebreak.people.testsupport.Fixtures;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-DECL-001..007, 009, 020..022, 030..036; END-030; SEAT-006 (setup); EVT-020..024 (handler side). Runs without a request, as a listener does. */
class DeclarationHandlerTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
    }

    private DeclaredFacts facts(UUID eventId, Actor actor, IncidentId incident, boolean restricted, String title, String severity, ServiceId... services) {
        return new DeclaredFacts(eventId, f.w.orgA, incident, actor, 1, title, severity, restricted, Set.of(services));
    }

    private DeclaredFacts declare(Actor actor, ServiceId... services) {
        return facts(UUID.randomUUID(), actor, f.w.inc1, false, "Checkout latency", "SEV2", services);
    }

    private Actor user(UserId u) {
        return new Actor.UserActor(u);
    }

    private List<PageView> pages(IncidentId incident) {
        f.w.as(f.w.alice);
        List<PageView> list = f.paging.list(incident);
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        return list;
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    @Test
    void declarerBecomesIcAndParticipant() {
        f.declaration.handle(declare(user(f.w.alice)));
        assertThat(f.events.of(RoleAssigned.class)).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo(RoleAssignmentKind.DEFAULT_DECLARER);
            assertThat(e.roleKey()).isEqualTo("IC");
            assertThat(e.userId()).isEqualTo(f.w.alice);
        });
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> {
            assertThat(e.userId()).isEqualTo(f.w.alice);
            assertThat(e.joinSource()).isEqualTo(JoinSource.DECLARER);
        });
        assertThat(f.events.of(AuditEvent.class)).anySatisfy(a -> assertThat(a.entityType()).isEqualTo("RoleAssignment"));
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.alice);
    }

    @Test
    void anyPersonDeclaringBecomesIcWhateverTheSource() {
        f.declaration.handle(declare(user(f.w.bob)));
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.bob);
    }

    @Test
    void twoAffectedServicesGiveTwoDeclarationPages() {
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd, f.w.svcOg));
        List<PageView> pages = pages(f.w.inc1);
        assertThat(pages).hasSize(2).allSatisfy(p -> {
            assertThat(p.reason()).isEqualTo(PageReason.DECLARATION);
            assertThat(p.targetType()).isEqualTo(TargetType.SERVICE);
            assertThat(p.state()).isEqualTo(PageState.DISPATCHED);
        });
        assertThat(f.events.of(PageTriggered.class)).hasSize(2).allSatisfy(e -> assertThat(e.reason()).isEqualTo(PageReason.DECLARATION));
        assertThat(f.events.of(PageDispatched.class)).hasSize(2);
    }

    @Test
    void theToolEscalationPolicyIsTriggeredOnce() {
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd));
        assertThat(f.pagerduty.triggers).singleElement().satisfies(t -> assertThat(t.ref().externalId()).isEqualTo("pd-ext"));
        PageView p = pages(f.w.inc1).get(0);
        assertThat(p.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(p.tool()).isEqualTo(OnCallTool.PAGERDUTY);
        assertThat(p.providerRef()).isNotBlank();
    }

    @Test
    void noAffectedServicesMeansNoPage() {
        f.declaration.handle(declare(user(f.w.alice)));
        assertThat(pages(f.w.inc1)).isEmpty();
        assertThat(f.events.of(PageTriggered.class)).isEmpty();
    }

    @Test
    void restrictedDeclarationPageHidesTheTitle() {
        f.declaration.handle(facts(UUID.randomUUID(), user(f.w.alice), f.w.incR, true, Fixtures.World.SECRET_TITLE, "SEV1", f.w.svcPd));
        assertThat(f.pagerduty.triggers).singleElement().satisfies(t -> {
            assertThat(t.message().title()).isNull();
            assertThat(t.message().severity()).isEqualTo("SEV1");
            assertThat(t.message().text()).doesNotContain(Fixtures.World.SECRET_TITLE);
        });
        assertThat(f.jdbc.sql("select count(*) from people_page where title is not null").query(Integer.class).single()).isZero();
        assertThat(f.events.all().toString()).doesNotContain(Fixtures.World.SECRET_TITLE);
    }

    @Test
    void declarationPagingMakesThePagedOnCallAMemberWithPagedParticipation() {
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        f.declaration.handle(facts(UUID.randomUUID(), user(f.w.alice), f.w.incR, true, "t", "SEV1", f.w.svcPd));
        assertThat(f.w.incidents.memberCalls).anySatisfy(c -> {
            assertThat(c.user()).isEqualTo(f.w.carol);
            assertThat(c.incident()).isEqualTo(f.w.incR);
        });
        assertThat(f.w.paged.grants).singleElement().satisfies(g -> assertThat(g.user()).isEqualTo(f.w.carol));
    }

    @Test
    void severitySnapshotAndTriggeringActorAreRecorded() {
        Actor alice = user(f.w.alice);
        f.declaration.handle(facts(UUID.randomUUID(), alice, f.w.inc1, false, "t", "SEV1", f.w.svcPd));
        assertThat(pages(f.w.inc1).get(0).severity()).isEqualTo("SEV1");
        assertThat(f.jdbc.sql("select triggered_by from people_page").query(String.class).single()).isEqualTo("USER:" + f.w.alice.value());
    }

    @Test
    void alertOrSystemDeclarationLeavesTheIcEmptyButStillPages() {
        f.declaration.handle(declare(new Actor.SystemActor("alerts"), f.w.svcPd));
        assertThat(f.events.of(RoleAssigned.class)).isEmpty();
        assertThat(f.events.of(ParticipantJoined.class)).isEmpty();
        assertThat(pages(f.w.inc1)).hasSize(1);
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).isEmpty();
        f.declaration.handle(declare(new Actor.IntegrationActor("slack"), f.w.svcOg));
        assertThat(f.events.of(RoleAssigned.class)).isEmpty();
    }

    @Test
    void redeliveryOfTheSameEventChangesNothing() {
        DeclaredFacts e = declare(user(f.w.alice), f.w.svcPd, f.w.svcOg);
        f.declaration.handle(e);
        int events = f.events.all().size();
        f.declaration.handle(e);
        assertThat(f.events.all()).hasSize(events);
        assertThat(pages(f.w.inc1)).hasSize(2);
    }

    @Test
    void aReplayWithANewEventIdCreatesNoSecondPageIcOrSession() {
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd, f.w.svcOg));
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd, f.w.svcOg));
        assertThat(pages(f.w.inc1)).hasSize(2);
        assertThat(f.events.of(RoleAssigned.class)).hasSize(1);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(1);
        assertThat(f.pagerduty.triggers).hasSize(1);
    }

    @Test
    void aServiceListedTwiceIsPagedOnce() {
        f.declaration.handle(new DeclaredFacts(UUID.randomUUID(), f.w.orgA, f.w.inc1, user(f.w.alice), 1, "t", "SEV2", false,
                new java.util.LinkedHashSet<>(List.of(f.w.svcPd, f.w.svcPd))));
        assertThat(pages(f.w.inc1)).hasSize(1);
    }

    @Test
    void anUnknownServiceFailsItsPageWithoutStoppingTheOthers() {
        ServiceId unknown = new ServiceId(UUID.randomUUID());
        f.declaration.handle(declare(user(f.w.alice), unknown, f.w.svcOg));
        List<PageView> pages = pages(f.w.inc1);
        assertThat(pages).hasSize(2);
        assertThat(pages).filteredOn(p -> p.targetId().equals(unknown.value())).singleElement().satisfies(p -> assertThat(p.state()).isEqualTo(PageState.FAILED));
        assertThat(pages).filteredOn(p -> p.targetId().equals(f.w.svcOg.value())).singleElement()
                .satisfies(p -> assertThat(p.state()).isEqualTo(PageState.DISPATCHED));
    }

    @Test
    void oneToolDownFallsBackWhileTheOtherIsUsed() {
        f.pagerduty.latency = Duration.ofMillis(900);
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd, f.w.svcOg));
        List<PageView> pages = pages(f.w.inc1);
        assertThat(pages).filteredOn(p -> p.targetId().equals(f.w.svcOg.value())).singleElement()
                .satisfies(p -> assertThat(p.route()).isEqualTo(PageRoute.ON_CALL_TOOL));
        assertThat(pages).filteredOn(p -> p.targetId().equals(f.w.svcPd.value())).singleElement().satisfies(p -> {
            assertThat(p.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
            assertThat(p.state()).isEqualTo(PageState.DISPATCHED);
        });
    }

    @Test
    void redeliveryAfterTheIcWasReassignedKeepsTheNewIc() {
        DeclaredFacts e = declare(user(f.w.alice));
        f.declaration.handle(e);
        f.w.as(f.w.alice);
        var ic = f.roles.requireKey(f.w.orgA, "IC");
        f.assignments.assign(f.w.inc1, ic.id(), f.w.bob, "handover");
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        f.declaration.handle(declare(user(f.w.alice)));
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.bob);
        assertThat(f.assignments.history(f.w.inc1)).filteredOn(r -> r.kind() == RoleAssignmentKind.DEFAULT_DECLARER).hasSize(1);
    }

    @Test
    void aManualPageDoesNotBlockTheDeclarationPage() {
        f.w.as(f.w.alice);
        f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd));
        assertThat(pages(f.w.inc1)).extracting(PageView::reason).containsExactlyInAnyOrder(PageReason.MANUAL, PageReason.DECLARATION);
    }

    @Test
    void declarerWhoIsAlsoOnCallHasOneSession() {
        f.pagerduty.responders = List.of(named("Alice", "alice@example.test"));
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd));
        assertThat(f.participantRepo.sessions(f.w.inc1, f.w.alice)).hasSize(1);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(1);
    }

    @Test
    void aCrashBeforeTheLastStepIsRepairedByTheRedelivery() {
        DeclaredFacts e = declare(user(f.w.alice), f.w.svcPd, f.w.svcOg);
        f.declaration.handle(e);
        f.jdbc.sql("delete from people_processed_event").update();
        f.declaration.handle(e);
        assertThat(pages(f.w.inc1)).hasSize(2);
        assertThat(f.events.of(RoleAssigned.class)).hasSize(1);
        assertThat(f.pagerduty.triggers).hasSize(1);
        assertThat(f.processed.seen(e.eventId())).isTrue();
    }

    @Test
    void aDeclarationThatArrivesAfterTheIncidentEndedPagesNobody() {
        f.processed.setEnded(f.w.orgA, f.w.inc1, true);
        f.declaration.handle(declare(user(f.w.alice), f.w.svcPd));
        assertThat(pages(f.w.inc1)).isEmpty();
        assertThat(f.pagerduty.triggers).isEmpty();
    }
}
