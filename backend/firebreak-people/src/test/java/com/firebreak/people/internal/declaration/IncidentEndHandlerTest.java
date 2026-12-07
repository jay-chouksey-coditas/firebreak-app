package com.firebreak.people.internal.declaration;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.Actor;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageCancelled;
import com.firebreak.people.api.events.PageUnacknowledged;
import com.firebreak.people.api.events.ParticipantLeft;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-END-001..006, 020..022, 030, 031, 033; SEAT-006. Runs without a request, as a listener does. */
class IncidentEndHandlerTest {

    PeopleFixture f;
    final Actor actor = new Actor.SystemActor("incident");

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private PageView toolPage() {
        f.pagerduty.responders = List.of(new OnCallResponder(null, "Carol", "carol@example.test", 1, null));
        return f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
    }

    private PageView directPage() {
        return f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
    }

    private void end(UUID eventId, boolean ended) {
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
        f.ended.handle(new IncidentEndedFacts(eventId, f.w.orgA, f.w.inc1, actor, ended, "Incident resolved"));
    }

    private PageState state(PageView v) {
        return f.pageRepo.find(v.id()).orElseThrow().state();
    }

    @Test
    void resolvingCancelsOpenPagesResolvesTheToolAndClosesSessions() {
        PageView tool = toolPage();
        PageView direct = directPage();
        f.participants.join(f.w.orgA, f.w.inc1, f.w.alice, JoinSource.DECLARER, f.caller.actor());
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, JoinSource.SELF, f.caller.actor());
        f.participants.join(f.w.orgA, f.w.inc1, f.w.dan, JoinSource.SELF, f.caller.actor());
        f.events.clear();
        end(UUID.randomUUID(), true);
        assertThat(state(tool)).isEqualTo(PageState.CANCELLED);
        assertThat(state(direct)).isEqualTo(PageState.CANCELLED);
        assertThat(f.pageRepo.find(tool.id()).orElseThrow().endReason()).isEqualTo("Incident resolved");
        assertThat(f.pagerduty.resolved).containsExactly(tool.providerRef());
        assertThat(f.events.of(PageCancelled.class)).hasSize(2);
        assertThat(f.events.of(ParticipantLeft.class)).hasSize(3).allSatisfy(e -> assertThat(e.leaveReason()).isEqualTo(LeaveReason.INCIDENT_ENDED));
        assertThat(f.participantRepo.openSessions(f.w.inc1)).isEmpty();
    }

    @Test
    void declinedIsHandledTheSameWay() {
        PageView direct = directPage();
        end(UUID.randomUUID(), true);
        assertThat(state(direct)).isEqualTo(PageState.CANCELLED);
    }

    @Test
    void acknowledgedPagesStayAcknowledged() {
        PageView v = directPage();
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
        end(UUID.randomUUID(), true);
        assertThat(state(v)).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(f.events.of(PageCancelled.class)).isEmpty();
    }

    @Test
    void reopeningTriggersNothingAndClearsTheEndedFlag() {
        end(UUID.randomUUID(), true);
        assertThat(f.processed.ended(f.w.inc1)).isTrue();
        f.events.clear();
        end(UUID.randomUUID(), false);
        assertThat(f.processed.ended(f.w.inc1)).isFalse();
        assertThat(f.events.all()).isEmpty();
        assertThat(f.w.paged.ended).isEmpty();
    }

    @Test
    void activeHoursStopAtResolve() {
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, JoinSource.SELF, f.caller.actor());
        f.clock.advance(Duration.ofHours(2));
        end(UUID.randomUUID(), true);
        assertThat(f.events.of(ParticipantLeft.class)).singleElement().satisfies(e -> assertThat(e.activeDuration()).isEqualTo(Duration.ofHours(2)));
    }

    @Test
    void pendingEscalationTimersAreCleared() {
        directPage();
        end(UUID.randomUUID(), true);
        f.clock.advance(Duration.ofMinutes(15));
        f.sweeper.runDue();
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.voice.calls).isEmpty();
        assertThat(f.events.of(PageUnacknowledged.class)).isEmpty();
    }

    @Test
    void aFailingToolResolveStillCancelsThePageLocally() {
        PageView tool = toolPage();
        f.pagerduty.resolveFailure = new IllegalStateException("PagerDuty is down");
        end(UUID.randomUUID(), true);
        assertThat(state(tool)).isEqualTo(PageState.CANCELLED);
    }

    @Test
    void redeliveryChangesNothing() {
        toolPage();
        directPage();
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, JoinSource.SELF, f.caller.actor());
        UUID id = UUID.randomUUID();
        end(id, true);
        int events = f.events.all().size();
        end(id, true);
        assertThat(f.events.all()).hasSize(events);
        assertThat(f.pagerduty.resolved).hasSize(1);
        // even a copy under a new id finds nothing left to do
        end(UUID.randomUUID(), true);
        assertThat(f.events.all()).hasSize(events);
        assertThat(f.pagerduty.resolved).hasSize(1);
    }

    @Test
    void statesThatAreNotTheEndAreIgnoredByTheListenerContract() {
        // the listener turns MITIGATED and the like into ended=false: pages and sessions are not touched
        PageView v = directPage();
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, JoinSource.SELF, f.caller.actor());
        end(UUID.randomUUID(), false);
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
        assertThat(f.participantRepo.openSessions(f.w.inc1)).hasSize(1);
    }

    @Test
    void rolesStayAfterResolve() {
        f.declaration.handle(new DeclaredFacts(UUID.randomUUID(), f.w.orgA, f.w.inc1, new Actor.UserActor(f.w.bob), 1, "t", "SEV2", false, java.util.Set.of()));
        end(UUID.randomUUID(), true);
        f.w.as(f.w.alice);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.bob);
    }

    @Test
    void pagedParticipationEndsForEveryPagedUser() {
        f.w.as(f.w.alice);
        f.paging.page(f.w.inc1, PageTarget.person(f.w.vera), PageOptions.none());
        end(UUID.randomUUID(), true);
        assertThat(f.w.paged.ended).singleElement().satisfies(g -> {
            assertThat(g.user()).isEqualTo(f.w.vera);
            assertThat(g.incident()).isEqualTo(f.w.inc1);
        });
    }

    @Test
    void aToolAckAfterResolveChangesNothing() {
        PageView tool = toolPage();
        end(UUID.randomUUID(), true);
        f.events.clear();
        f.paging.recordProviderAck(f.w.orgA, com.firebreak.people.api.OnCallTool.PAGERDUTY, tool.providerRef(),
                new com.firebreak.people.api.spi.ExternalResponder("x", "Carol", "carol@example.test"), PeopleFixture.T0);
        assertThat(state(tool)).isEqualTo(PageState.CANCELLED);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void resolvedBeforeDeclaredStopsTheDeclarationPaging() {
        end(UUID.randomUUID(), true);
        f.declaration.handle(new DeclaredFacts(UUID.randomUUID(), f.w.orgA, f.w.inc1, actor, 1, "t", "SEV2", false, java.util.Set.of(f.w.svcPd)));
        assertThat(f.pagerduty.triggers).isEmpty();
    }
}
