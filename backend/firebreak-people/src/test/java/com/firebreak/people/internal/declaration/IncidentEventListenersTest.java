package com.firebreak.people.internal.declaration;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.IncidentDeclared;
import com.firebreak.incident.api.events.IncidentStateChanged;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageCancelled;
import com.firebreak.people.api.events.ParticipantLeft;
import com.firebreak.people.testsupport.PeopleFixture;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;

/**
 * TC-PPL-EVT-020..024, END-030 (out of order), DECL-021 (redelivery): the listeners turn the two incident events into
 * handler facts. Runs without a request, as the asynchronous listener does.
 */
class IncidentEventListenersTest {

    PeopleFixture f;
    IncidentEventListeners listeners;
    final Instant now = Instant.parse("2026-12-04T10:00:00Z");

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        listeners = new IncidentEventListeners(f.declaration, f.ended, f.w.incidents);
    }

    private IncidentDeclared declared(UUID eventId, Actor actor, IncidentId incident, Visibility visibility, ServiceId... services) {
        return new IncidentDeclared(eventId, f.w.orgA, now, incident, actor, 1L, "Checkout latency", null, 2, null, visibility, Set.of(services), null,
                null, List.of(), null, now, now);
    }

    private IncidentStateChanged changed(UUID eventId, IncidentState from, IncidentState to, boolean reopened) {
        return new IncidentStateChanged(eventId, f.w.orgA, now, f.w.inc1, new Actor.SystemActor("incident"), from, to, "r", reopened, null,
                Visibility.STANDARD, false, false, false);
    }

    private List<PageView> pages() {
        f.w.as(f.w.alice);
        List<PageView> list = f.paging.list(f.w.inc1);
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        return list;
    }

    @Test
    void onlyTheTwoIncidentEventsAreConsumedAsModuleListeners() {
        List<String> params = Arrays.stream(IncidentEventListeners.class.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(ApplicationModuleListener.class))
                .map((Method m) -> m.getParameterTypes()[0].getSimpleName()).sorted().toList();
        assertThat(params).containsExactly("IncidentDeclared", "IncidentStateChanged");
    }

    @Test
    void declaredEventMakesTheDeclarerIcAndPagesEachAffectedServiceOnce() {
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd, f.w.svcOg));
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.alice);
        assertThat(pages()).hasSize(2).allSatisfy(p -> assertThat(p.reason()).isEqualTo(PageReason.DECLARATION));
    }

    @Test
    void redeliveryAndReplayWithAnotherEventIdChangeNothing() {
        UUID id = UUID.randomUUID();
        listeners.on(declared(id, new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        int events = f.events.all().size();
        listeners.on(declared(id, new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.bob), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        assertThat(f.events.all()).hasSize(events);
        assertThat(pages()).hasSize(1);
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.alice);
    }

    @Test
    void restrictedDeclarationCarriesNoTitleInTheStoredPage() {
        f.w.as(f.w.alice);
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.bob), f.w.incR, Visibility.RESTRICTED, f.w.svcPd));
        f.w.as(f.w.bob);
        List<PageView> pages = f.paging.list(f.w.incR);
        assertThat(pages).hasSize(1);
        assertThat(f.pagerduty.triggers).allSatisfy(t -> assertThat(t.message().title()).isNull());
    }

    @Test
    void resolvedEventCancelsOpenPagesAndClosesSessions() {
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        listeners.on(changed(UUID.randomUUID(), IncidentState.MITIGATED, IncidentState.RESOLVED, false));
        assertThat(pages()).allSatisfy(p -> assertThat(p.state()).isEqualTo(PageState.CANCELLED));
        assertThat(f.events.of(PageCancelled.class)).isNotEmpty();
        assertThat(f.events.of(ParticipantLeft.class)).hasSize(1);
    }

    @Test
    void declinedAndClosedAlsoEnd() {
        for (IncidentState s : List.of(IncidentState.DECLINED, IncidentState.CLOSED, IncidentState.POST_INCIDENT_REVIEW)) {
            PeopleFixture g = new PeopleFixture();
            g.w.ctx.org = null;
            g.w.ctx.actor = null;
            var l = new IncidentEventListeners(g.declaration, g.ended, g.w.incidents);
            l.on(new IncidentDeclared(UUID.randomUUID(), g.w.orgA, now, g.w.inc1, new Actor.UserActor(g.w.alice), 1L, "t", null, 2, null,
                    Visibility.STANDARD, Set.of(g.w.svcPd), null, null, List.of(), null, now, now));
            l.on(new IncidentStateChanged(UUID.randomUUID(), g.w.orgA, now, g.w.inc1, new Actor.SystemActor("incident"), IncidentState.DECLARED, s, "r",
                    false, null, Visibility.STANDARD, false, false, false));
            g.w.as(g.w.alice);
            assertThat(g.paging.list(g.w.inc1)).as(s.name()).allSatisfy(p -> assertThat(p.state()).isEqualTo(PageState.CANCELLED));
        }
    }

    @Test
    void ordinaryStateChangesTriggerNothing() {
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        int events = f.events.all().size();
        listeners.on(changed(UUID.randomUUID(), IncidentState.DECLARED, IncidentState.INVESTIGATING, false));
        listeners.on(changed(UUID.randomUUID(), IncidentState.INVESTIGATING, IncidentState.MITIGATED, false));
        assertThat(f.events.all()).hasSize(events);
        assertThat(pages()).allSatisfy(p -> assertThat(p.state()).isNotEqualTo(PageState.CANCELLED));
    }

    @Test
    void resolvedBeforeDeclaredStillStopsTheDeclarationPaging() {
        listeners.on(changed(UUID.randomUUID(), IncidentState.DECLARED, IncidentState.RESOLVED, false));
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.alice), f.w.inc1, Visibility.STANDARD, f.w.svcPd));
        assertThat(pages()).isEmpty();
        assertThat(f.pagerduty.triggers).isEmpty();
    }

    @Test
    void reopenedEventClearsTheEndedMarkAndTriggersNoPages() {
        listeners.on(changed(UUID.randomUUID(), IncidentState.DECLARED, IncidentState.RESOLVED, false));
        assertThat(f.processed.ended(f.w.inc1)).isTrue();
        int events = f.events.all().size();
        listeners.on(changed(UUID.randomUUID(), IncidentState.RESOLVED, IncidentState.INVESTIGATING, true));
        assertThat(f.processed.ended(f.w.inc1)).isFalse();
        assertThat(f.events.all()).hasSize(events);
        assertThat(pages()).isEmpty();
    }

    @Test
    void declaredWithoutAnAliveRequestStillUsesTheEventFacts() {
        // no request and the incident unknown to incident.api: severity falls back, nothing throws
        IncidentId unknown = new IncidentId(UUID.randomUUID());
        listeners.on(declared(UUID.randomUUID(), new Actor.UserActor(f.w.alice), unknown, Visibility.STANDARD, f.w.svcPd));
        assertThat(f.pageRepo.byIncident(unknown)).hasSize(1);
    }
}
