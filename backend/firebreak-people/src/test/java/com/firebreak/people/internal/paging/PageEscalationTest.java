package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.NotFoundException;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.api.events.PageAcknowledged;
import com.firebreak.people.api.events.PageUnacknowledged;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-FALLBACK-005..009, 012, 021, 022, 030..036; END-006. Timers run on the fake clock through the sweeper. */
class PageEscalationTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private PageView pageBob(PageChannel... channels) {
        return f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, channels.length == 0 ? null : List.of(channels)));
    }

    private void minutes(long m) {
        f.clock.advance(Duration.ofMinutes(m));
        f.sweeper.runDue();
    }

    private PageState state(PageView v) {
        return f.pageRepo.find(v.id()).orElseThrow().state();
    }

    @Test
    void channelsEscalateEveryFiveMinutesThenThePageIsUnacknowledged() {
        PageView v = pageBob();
        assertThat(f.push.calls).hasSize(1);
        assertThat(f.sms.calls).isEmpty();
        minutes(4);
        assertThat(f.sms.calls).isEmpty();
        minutes(1);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).isEmpty();
        minutes(5);
        assertThat(f.voice.calls).hasSize(1);
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
        minutes(5);
        assertThat(state(v)).isEqualTo(PageState.UNACKNOWLEDGED);
        PageView after = f.paging.list(f.w.inc1).get(0);
        assertThat(after.endedAt()).isEqualTo(PeopleFixture.T0.plus(Duration.ofMinutes(15)));
        assertThat(after.deliveries()).extracting(d -> d.channel()).containsExactly(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE);
        assertThat(f.events.of(PageUnacknowledged.class)).singleElement().satisfies(e -> assertThat(e.pageId()).isEqualTo(v.id()));
        // nothing more happens afterwards
        minutes(30);
        assertThat(f.events.of(PageUnacknowledged.class)).hasSize(1);
        assertThat(f.push.calls).hasSize(1);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).hasSize(1);
    }

    @Test
    void acknowledgementStopsTheEscalation() {
        PageView v = pageBob();
        minutes(5);
        f.clock.advance(Duration.ofMinutes(2));
        f.w.as(f.w.bob);
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
        minutes(10);
        assertThat(f.voice.calls).isEmpty();
        assertThat(state(v)).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(f.events.of(PageUnacknowledged.class)).isEmpty();
        assertThat(f.pageRepo.find(v.id()).orElseThrow().nextEscalationAt()).isNull();
    }

    @Test
    void customTimeoutIsUsed() {
        f.settings.update(f.w.orgA, new PeopleSettings(List.of(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE), Duration.ofMinutes(2), null));
        PageView v = pageBob();
        minutes(2);
        assertThat(f.sms.calls).hasSize(1);
        minutes(2);
        assertThat(f.voice.calls).hasSize(1);
        minutes(1);
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
        minutes(1);
        assertThat(state(v)).isEqualTo(PageState.UNACKNOWLEDGED);
        assertThat(f.paging.list(f.w.inc1).get(0).endedAt()).isEqualTo(PeopleFixture.T0.plus(Duration.ofMinutes(6)));
    }

    @Test
    void escalationFollowsTheConfiguredChannelOrder() {
        f.settings.update(f.w.orgA, new PeopleSettings(List.of(PageChannel.SMS, PageChannel.VOICE, PageChannel.PUSH), Duration.ofMinutes(5), null));
        pageBob();
        assertThat(f.sms.calls).hasSize(1);
        minutes(5);
        assertThat(f.voice.calls).hasSize(1);
        assertThat(f.push.calls).isEmpty();
        minutes(5);
        assertThat(f.push.calls).hasSize(1);
    }

    @Test
    void singleChannelListEndsUnacknowledgedAfterOneTimeout() {
        PageView v = pageBob(PageChannel.SMS);
        minutes(5);
        assertThat(state(v)).isEqualTo(PageState.UNACKNOWLEDGED);
        assertThat(f.sms.calls).hasSize(1);
    }

    @Test
    void toolPagesAreNeverReEscalatedByUs() {
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        minutes(60);
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
        assertThat(f.push.calls).isEmpty();
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.events.of(PageUnacknowledged.class)).isEmpty();
    }

    @Test
    void lateUndeliveredSmsStartsTheNextChannelAtOnce() {
        PageView v = pageBob(PageChannel.SMS, PageChannel.VOICE);
        f.paging.recordDeliveryStatus(v.id(), PageChannel.SMS, DeliveryStatus.UNDELIVERED, "carrier rejected");
        PageView after = f.paging.list(f.w.inc1).get(0);
        assertThat(after.deliveries().get(0).result()).isEqualTo(DeliveryStatus.UNDELIVERED);
        assertThat(after.deliveries().get(0).error()).isEqualTo("carrier rejected");
        assertThat(f.voice.calls).hasSize(1);
        // the clock was not moved: the timer for the next step starts from now
        assertThat(f.pageRepo.find(v.id()).orElseThrow().nextEscalationAt()).isEqualTo(PeopleFixture.T0.plus(Duration.ofMinutes(5)));
    }

    @Test
    void deliveredStatusUpdatesTheRecordWithoutEscalating() {
        PageView v = pageBob(PageChannel.SMS, PageChannel.VOICE);
        f.paging.recordDeliveryStatus(v.id(), PageChannel.SMS, DeliveryStatus.DELIVERED, null);
        assertThat(f.paging.list(f.w.inc1).get(0).deliveries().get(0).result()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(f.voice.calls).isEmpty();
    }

    @Test
    void unknownPageIsNotFoundAndHasNoSideEffects() {
        assertThatThrownBy(() -> f.paging.recordDeliveryStatus(new PageId(UUID.randomUUID()), PageChannel.SMS, DeliveryStatus.FAILED, "x"))
                .isInstanceOf(NotFoundException.class);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void lateFailureAfterAcknowledgementOrCancelIsRecordedButStartsNothing() {
        PageView acked = pageBob(PageChannel.SMS, PageChannel.VOICE);
        f.w.as(f.w.bob);
        f.paging.acknowledge(acked.id(), f.w.bob, AckSource.WEB);
        f.paging.recordDeliveryStatus(acked.id(), PageChannel.SMS, DeliveryStatus.UNDELIVERED, "late");
        assertThat(f.voice.calls).isEmpty();
        f.w.as(f.w.alice);
        PageView cancelled = pageBob(PageChannel.SMS, PageChannel.VOICE);
        f.paging.cancel(cancelled.id());
        f.paging.recordDeliveryStatus(cancelled.id(), PageChannel.SMS, DeliveryStatus.FAILED, "late");
        assertThat(f.voice.calls).isEmpty();
        assertThat(f.pageRepo.deliveries(cancelled.id()).get(0).result()).isEqualTo(DeliveryStatus.FAILED);
    }

    @Test
    void acknowledgementAtTheTimeoutInstantNeverEndsUnacknowledged() {
        PageView v = pageBob();
        f.clock.advance(Duration.ofMinutes(5));
        f.w.as(f.w.bob);
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.WEB);
        f.sweeper.runDue();
        assertThat(f.sms.calls).isEmpty();
        assertThat(state(v)).isEqualTo(PageState.ACKNOWLEDGED);
        // and the other order: the timer fires first, the ack still wins afterwards
        f.w.as(f.w.alice);
        PageView w = pageBob();
        f.clock.advance(Duration.ofMinutes(5));
        f.sweeper.runDue();
        f.w.as(f.w.bob);
        f.paging.acknowledge(w.id(), f.w.bob, AckSource.WEB);
        assertThat(state(w)).isEqualTo(PageState.ACKNOWLEDGED);
        assertThat(f.events.of(PageUnacknowledged.class)).isEmpty();
        assertThat(f.events.of(PageAcknowledged.class)).hasSize(2);
    }

    @Test
    void noDuplicateSmsWhenSlackFailsAndSmsIsNextInOrder() {
        f.slack.fails = true;
        PageView v = pageBob(PageChannel.SLACK, PageChannel.SMS, PageChannel.VOICE);
        assertThat(f.sms.calls).hasSize(1);
        minutes(5);
        minutes(5);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).hasSize(1);
        assertThat(state(v)).isEqualTo(PageState.UNACKNOWLEDGED);
    }

    @Test
    void settingsChangedMidPageDoNotAffectTheSnapshot() {
        PageView v = pageBob();
        f.settings.update(f.w.orgA, new PeopleSettings(List.of(PageChannel.VOICE), Duration.ofMinutes(10), null));
        minutes(5);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).isEmpty();
        assertThat(f.pageRepo.find(v.id()).orElseThrow().ackTimeout()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void timersSurviveARestart() {
        PageView v = pageBob();
        // a new process: new dispatcher and sweeper over the same database, nothing in memory
        PageDispatcher fresh = new PageDispatcher(f.pageRepo, f.uow, f.audit, f.w.catalog, f.w.directory, f.w.incidents, f.w.paged, f.oncall,
                new org.springframework.beans.factory.support.StaticListableBeanFactory(java.util.Map.of("pd", f.pagerduty))
                        .getBeanProvider(com.firebreak.people.api.spi.OnCallProvider.class),
                new org.springframework.beans.factory.support.StaticListableBeanFactory(
                        java.util.Map.of("push", f.push, "slack", f.slack, "sms", f.sms, "voice", f.voice))
                        .getBeanProvider(com.firebreak.people.api.spi.DirectPageChannel.class),
                f.timeouts, f.tokens, new PageMessageFactory(), (r, fb, l) -> { }, f.acks, f.clock);
        f.clock.advance(Duration.ofMinutes(5));
        new PageEscalationSweeper(fresh, f.pageRepo, f.clock).runDue();
        assertThat(f.sms.calls).hasSize(1);
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void aFailingNextChannelMovesOnImmediatelyToTheOneAfter() {
        f.sms.fails = true;
        pageBob();
        minutes(5);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).hasSize(1);
    }

    @Test
    void anUnavailableRemainingChannelIsSkippedAndTheWaitEnds() {
        PageView v = pageBob();
        f.sms.available = false;
        f.voice.available = false;
        minutes(5);
        assertThat(state(v)).isEqualTo(PageState.UNACKNOWLEDGED);
        assertThat(f.sms.calls).isEmpty();
    }

    @Test
    void everyRecipientOfATeamPageGetsTheNextChannel() {
        f.w.directory.team(f.w.teamPay, f.w.orgA, List.of(f.w.bob), List.of(), List.of(f.w.bob, f.w.dan), null);
        f.pagerduty.connected = false;
        f.paging.page(f.w.inc1, PageTarget.team(f.w.teamPay), PageOptions.none());
        assertThat(f.push.calls).hasSize(2);
        minutes(5);
        assertThat(f.sms.calls).hasSize(2);
    }

    @Test
    void cancelledOrEndedPagesAreNotEscalated() {
        PageView v = pageBob();
        assertThat(f.paging.cancelOpenPages(f.w.orgA, f.w.inc1, "Incident resolved", f.caller.actor())).isEqualTo(1);
        minutes(30);
        assertThat(state(v)).isEqualTo(PageState.CANCELLED);
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.events.of(PageUnacknowledged.class)).isEmpty();
        assertThat(f.paging.cancelOpenPages(f.w.orgA, f.w.inc1, "again", f.caller.actor())).isZero();
    }

    @Test
    void aPageLostBeforeDispatchIsDispatchedBySweeperAfterThirtySeconds() {
        f.executor.paused = true;
        PageView v = pageBob();
        assertThat(v.state()).isEqualTo(PageState.TRIGGERED);
        f.executor.paused = false;
        f.sweeper.runDue();
        assertThat(state(v)).isEqualTo(PageState.TRIGGERED);
        f.clock.advance(Duration.ofSeconds(31));
        f.sweeper.runDue();
        assertThat(state(v)).isEqualTo(PageState.DISPATCHED);
    }
}
