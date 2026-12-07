package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UserId;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageAcknowledged;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.spi.ExternalResponder;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-ACK-001..007, 022..027, 030..036; SEAT-002 (participant side), 004, 005; PAGE-057/058; EVT-009, 013, 025, 026. */
class AckServiceTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    private static ExternalResponder who(String name, String email) {
        return new ExternalResponder("ext-1", name, email);
    }

    private PageView pageBob() {
        return f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
    }

    private PageRow row(PageView v) {
        return f.pageRepo.find(v.id()).orElseThrow();
    }

    @Test
    void toolWebhookAcknowledgesByEmailMatchWithSourceAndTimeOfTheTool() {
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        Instant at = PeopleFixture.T0.plusSeconds(90);
        f.clock.advance(Duration.ofMinutes(2));
        f.events.clear();
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, v.providerRef(), who("Carol", "carol@example.test"), at);
        PageRow r = row(v);
        assertThat(r.state()).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(r.ackedBy()).isEqualTo(f.w.carol);
        assertThat(r.ackSource()).isEqualTo(AckSource.TOOL);
        assertThat(r.ackedAt()).isEqualTo(at);
        assertThat(f.events.of(PageAcknowledged.class)).singleElement().satisfies(e -> {
            assertThat(e.acknowledgedBy()).isEqualTo(f.w.carol);
            assertThat(e.ackAt()).isEqualTo(at);
            assertThat(e.ackSource()).isEqualTo(AckSource.TOOL);
        });
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> {
            assertThat(e.userId()).isEqualTo(f.w.carol);
            assertThat(e.joinSource()).isEqualTo(JoinSource.PAGE_ACK);
        });
    }

    @Test
    void sessionAcknowledgementByARecipient() {
        PageView v = pageBob();
        f.w.as(f.w.bob);
        PageView acked = f.paging.acknowledge(v.id(), f.w.bob, AckSource.WEB);
        assertThat(acked.state()).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(acked.ackSource()).isEqualTo(AckSource.WEB);
        assertThat(acked.acknowledgedBy()).isEqualTo(f.w.bob);
        assertThat(acked.acknowledgedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(f.participantRepo.sessions(f.w.inc1, f.w.bob)).hasSize(1);
    }

    @Test
    void smsVoiceAndSlackRepliesKeepTheirSource() {
        for (AckSource source : List.of(AckSource.SMS, AckSource.VOICE, AckSource.SLACK, AckSource.LINK)) {
            PageView v = pageBob();
            assertThat(f.paging.acknowledge(v.id(), f.w.bob, source).ackSource()).isEqualTo(source);
        }
    }

    @Test
    void ackGrantsMembershipOfARestrictedIncident() {
        PageView v = f.paging.page(f.w.incR, PageTarget.person(f.w.carol), PageOptions.none());
        f.paging.acknowledge(v.id(), f.w.carol, AckSource.LINK);
        assertThat(f.w.incidents.membersOf(f.w.incR)).contains(f.w.carol);
        assertThat(f.w.incidents.memberCalls).filteredOn(c -> c.user().equals(f.w.carol)).isNotEmpty();
        assertThat(f.participantRepo.sessions(f.w.incR, f.w.carol)).hasSize(1);
    }

    @Test
    void ackedPageIsAcknowledgedOnceWithTheSameTimeInEventAndView() {
        PageView v = pageBob();
        f.events.clear();
        PageView acked = f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
        assertThat(f.events.of(PageAcknowledged.class)).singleElement().satisfies(e -> {
            assertThat(e.ackAt()).isEqualTo(acked.acknowledgedAt());
            assertThat(e.pageId()).isEqualTo(v.id());
            assertThat(e.incidentId()).isEqualTo(f.w.inc1);
        });
        assertThat(f.events.of(AuditEvent.class)).anySatisfy(a -> {
            assertThat(a.entityType()).isEqualTo("Page");
            assertThat(a.after()).contains("ACKNOWLEDGED").contains("SMS");
        });
    }

    @Test
    void onlyRecipientsMayAcknowledgeFromASessionAndOnlyForThemselves() {
        PageView v = pageBob();
        f.w.as(f.w.dan);
        assertThatThrownBy(() -> f.paging.acknowledge(v.id(), f.w.dan, AckSource.WEB)).isInstanceOf(ForbiddenException.class);
        f.w.as(f.w.bob);
        assertThatThrownBy(() -> f.paging.acknowledge(v.id(), f.w.dan, AckSource.WEB)).isInstanceOf(ForbiddenException.class);
        assertThat(row(v).state()).isEqualTo(PageState.DISPATCHED);
        PageView restricted = f.paging.page(f.w.incR, PageTarget.person(f.w.carol), PageOptions.none());
        f.w.as(f.w.dan);
        assertThatThrownBy(() -> f.paging.acknowledge(restricted.id(), f.w.dan, AckSource.WEB)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void otherOrganisationOrUnknownPageIsNotFound() {
        PageView v = pageBob();
        f.w.as(f.w.orgB, f.w.zoe);
        assertThatThrownBy(() -> f.paging.acknowledge(v.id(), f.w.zoe, AckSource.WEB)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.paging.acknowledge(new PageId(UUID.randomUUID()), f.w.zoe, AckSource.WEB)).isInstanceOf(NotFoundException.class);
        assertThat(row(v).state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void cancelledAndFailedPagesConflict() {
        PageView cancelled = pageBob();
        f.paging.cancel(cancelled.id());
        f.events.clear();
        assertThatThrownBy(() -> f.paging.acknowledge(cancelled.id(), f.w.bob, AckSource.SMS)).isInstanceOf(ConflictException.class);
        f.push.fails = true;
        f.sms.fails = true;
        f.voice.fails = true;
        PageView failed = pageBob();
        assertThatThrownBy(() -> f.paging.acknowledge(failed.id(), f.w.bob, AckSource.SMS)).isInstanceOf(ConflictException.class);
        assertThat(f.events.of(PageAcknowledged.class)).isEmpty();
        assertThat(row(cancelled).state()).isEqualTo(PageState.CANCELLED);
    }

    @Test
    void aLateAckOnAnUnacknowledgedPageIsAccepted() {
        PageView v = pageBob();
        f.clock.advance(Duration.ofMinutes(5));
        f.sweeper.runDue();
        f.clock.advance(Duration.ofMinutes(5));
        f.sweeper.runDue();
        f.clock.advance(Duration.ofMinutes(5));
        f.sweeper.runDue();
        assertThat(row(v).state()).isEqualTo(PageState.UNACKNOWLEDGED);
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.LINK);
        assertThat(row(v).state()).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(f.participantRepo.sessions(f.w.inc1, f.w.bob)).hasSize(1);
    }

    @Test
    void unknownProviderReferenceIsBufferedAndNeverThrows() {
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, "nope", who("X", "x@example.test"), PeopleFixture.T0);
        assertThat(f.jdbc.sql("select count(*) from people_pending_ack").query(Integer.class).single()).isEqualTo(1);
        f.paging.recordProviderAck(null, null, null, null, null);
    }

    @Test
    void anotherOrganisationsProviderReferenceChangesNothing() {
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        f.paging.recordProviderAck(f.w.orgB, OnCallTool.PAGERDUTY, v.providerRef(), who("Carol", "carol@example.test"), PeopleFixture.T0);
        assertThat(row(v).state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.events.of(PageAcknowledged.class)).isEmpty();
    }

    @Test
    void anAckThatArrivesBeforeTheProviderReferenceIsStoredIsNotLost() {
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        f.executor.paused = true;
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, "pagerduty-1", who("Carol", "carol@example.test"), PeopleFixture.T0);
        assertThat(row(v).state()).isEqualTo(PageState.TRIGGERED);
        f.executor.resume();
        PageRow r = row(v);
        assertThat(r.state()).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(r.ackedBy()).isEqualTo(f.w.carol);
        assertThat(f.jdbc.sql("select count(*) from people_pending_ack").query(Integer.class).single()).isZero();
        assertThat(f.events.of(PageAcknowledged.class)).hasSize(1);
    }

    @Test
    void staleBufferedAcksAreDropped() {
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, "pagerduty-1", who("Carol", "carol@example.test"), PeopleFixture.T0);
        f.clock.advance(Duration.ofMinutes(10));
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        assertThat(row(v).state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void firstAckWinsAndLaterAcksOnlyMakeParticipants() {
        f.w.directory.team(f.w.teamPay, f.w.orgA, List.of(f.w.bob), List.of(), List.of(f.w.bob, f.w.dan), null);
        f.pagerduty.connected = false;
        PageView v = f.paging.page(f.w.inc1, PageTarget.team(f.w.teamPay), PageOptions.none());
        f.events.clear();
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
        f.clock.advance(Duration.ofSeconds(5));
        PageView second = f.paging.acknowledge(v.id(), f.w.dan, AckSource.LINK);
        assertThat(second.acknowledgedBy()).isEqualTo(f.w.bob);
        assertThat(f.events.of(PageAcknowledged.class)).hasSize(1);
        assertThat(f.participantRepo.sessions(f.w.inc1, f.w.dan)).hasSize(1);
        assertThat(second.deliveries()).anySatisfy(d -> {
            assertThat(d.recipient()).isEqualTo("Dan");
            assertThat(d.error()).startsWith("Acknowledged");
        });
        // dan again: still only one record
        f.paging.acknowledge(v.id(), f.w.dan, AckSource.LINK);
        assertThat(f.paging.list(f.w.inc1).get(0).deliveries().stream().filter(d -> d.error() != null && d.error().startsWith("Acknowledged")))
                .hasSize(1);
    }

    @Test
    void sameUserTwiceIsANoOp() {
        PageView v = pageBob();
        f.events.clear();
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.LINK);
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.LINK);
        assertThat(f.events.of(PageAcknowledged.class)).hasSize(1);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(1);
        assertThat(f.paging.list(f.w.inc1).get(0).deliveries()).hasSize(1);
    }

    @Test
    void concurrentToolAndLinkAcksTransitionExactlyOnce() throws Exception {
        for (int round = 0; round < 5; round++) {
            f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
            PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
            f.events.clear();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> fs = new ArrayList<>();
            fs.add(pool.submit(() -> {
                go.await();
                f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, v.providerRef(), who("Carol", "carol@example.test"), PeopleFixture.T0);
                return null;
            }));
            fs.add(pool.submit(() -> {
                go.await();
                f.paging.acknowledge(v.id(), f.w.carol, AckSource.LINK);
                return null;
            }));
            go.countDown();
            for (Future<?> x : fs) {
                x.get();
            }
            pool.shutdown();
            assertThat(f.events.of(PageAcknowledged.class)).hasSize(1);
            assertThat(row(v).state()).isEqualTo(PageState.ACKNOWLEDGED);
            assertThat(f.participantRepo.sessions(f.w.inc1, f.w.carol)).hasSize(1);
            f.events.clear();
        }
    }

    @Test
    void toolResponderWithoutAnAccountAcknowledgesWithoutAnAcker() {
        f.pagerduty.responders = List.of(named("Name Only", null));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        f.events.clear();
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, v.providerRef(), who("Name Only", null), PeopleFixture.T0);
        PageRow r = row(v);
        assertThat(r.state()).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(r.ackedBy()).isNull();
        assertThat(f.events.of(PageAcknowledged.class)).singleElement().satisfies(e -> assertThat(e.acknowledgedBy()).isNull());
        assertThat(f.events.of(ParticipantJoined.class)).isEmpty();
    }

    @Test
    void toolAckBeforeTheTriggerTimeIsClampedToTheTriggerTime() {
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, v.providerRef(), who("Carol", "carol@example.test"), PeopleFixture.T0.minusSeconds(2));
        assertThat(row(v).ackedAt()).isEqualTo(PeopleFixture.T0);
    }

    @Test
    void toolAckMatchesTheProvisionalUserOfThePageByEmail() {
        f.pagerduty.responders = List.of(named("Newbie", "newbie@ext.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        UserId provisional = v.recipients().get(0).userId();
        f.paging.recordProviderAck(f.w.orgA, OnCallTool.PAGERDUTY, v.providerRef(), who("Newbie", "NEWBIE@ext.test"), PeopleFixture.T0);
        assertThat(row(v).ackedBy()).isEqualTo(provisional);
        assertThat(f.participantRepo.sessions(f.w.inc1, provisional)).hasSize(1);
    }

    @Test
    void aViewerWhoAcknowledgesJoinsSeatlessButAResponderDoesNot() {
        PageView forVera = f.paging.page(f.w.incR, PageTarget.person(f.w.vera), PageOptions.none());
        f.events.clear();
        f.w.as(f.w.vera);
        f.paging.acknowledge(forVera.id(), f.w.vera, AckSource.WEB);
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> {
            assertThat(e.seatless()).isTrue();
            assertThat(e.joinSource()).isEqualTo(JoinSource.PAGE_ACK);
        });
        f.w.as(f.w.alice);
        PageView forBob = f.paging.page(f.w.incR, PageTarget.person(f.w.bob), PageOptions.none());
        f.events.clear();
        f.paging.acknowledge(forBob.id(), f.w.bob, AckSource.SMS);
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> assertThat(e.seatless()).isFalse());
    }

    @Test
    void ackOfAPersonUnknownToTheOrganisationIsNotFound() {
        PageView v = pageBob();
        assertThatThrownBy(() -> f.paging.acknowledge(v.id(), new UserId(UUID.randomUUID()), AckSource.LINK)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void escalationStopsOnceAcknowledgedViaTheTool() {
        f.pagerduty.connected = false;
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcNone), PageOptions.none());
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.LINK);
        f.clock.advance(Duration.ofMinutes(30));
        f.sweeper.runDue();
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.paging.list(f.w.inc1).get(0).deliveries()).extracting(d -> d.channel()).containsExactly(PageChannel.PUSH);
    }
}
