package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-FALLBACK-001..004, 010, 011, 020, 023, 037, 038; PAGE-011, 015, 035, 060. The 3 s SPI timeout is scaled to 300 ms in the fixture. */
class PagingRoutingTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    private PageView page(PageTarget t) {
        return f.paging.page(f.w.inc1, t, PageOptions.none());
    }

    private static List<PageChannel> channels(PageView v) {
        return v.deliveries().stream().map(d -> d.channel()).toList();
    }

    @Test
    void toolTimeoutFallsBackToSmsAndVoiceForTheCachedOnCall() {
        f.pagerduty.responders = List.of(named("Dan", "dan@example.test"));
        f.oncall.forService(f.w.svcPd);
        f.clock.advance(Duration.ofMinutes(10));
        f.pagerduty.latency = Duration.ofMillis(900);
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
        assertThat(v.fallback()).isTrue();
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.sms.calls).singleElement().satisfies(c -> assertThat(c.to().userId()).isEqualTo(f.w.dan));
        assertThat(f.voice.calls).singleElement().satisfies(c -> assertThat(c.to().userId()).isEqualTo(f.w.dan));
        assertThat(f.pagerduty.triggers).isEmpty();
        assertThat(f.events.of(PageDispatched.class)).singleElement().satisfies(e -> {
            assertThat(e.fallback()).isTrue();
            assertThat(e.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
            assertThat(e.channels()).containsExactly(PageChannel.SMS, PageChannel.VOICE);
        });
    }

    @Test
    void toolErrorWithoutCacheFallsBackToTheEscalationContacts() {
        f.pagerduty.failure = new IllegalStateException("PagerDuty is down");
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
        assertThat(v.recipients()).extracting(r -> r.userId()).containsExactly(f.w.bob);
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).hasSize(1);
    }

    @Test
    void toolAnsweringJustInsideTheTimeoutIsNotAFailure() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        f.pagerduty.latency = Duration.ofMillis(250);
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(v.fallback()).isFalse();
    }

    @Test
    void aToolThatRecoversLaterDoesNotDispatchAgain() {
        f.pagerduty.latency = Duration.ofMillis(900);
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
        f.pagerduty.latency = Duration.ZERO;
        f.sweeper.runDue();
        assertThat(f.pagerduty.triggers).isEmpty();
        assertThat(f.pageRepo.find(v.id()).orElseThrow().route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
    }

    @Test
    void slackFailureStillSendsSmsAndVoice() {
        f.slack.fails = true;
        PageView v = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.SLACK)));
        assertThat(v.deliveries().get(0).channel()).isEqualTo(PageChannel.SLACK);
        assertThat(v.deliveries().get(0).result()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(v.deliveries().get(0).error()).isNotBlank();
        assertThat(f.sms.calls).hasSize(1);
        assertThat(f.voice.calls).hasSize(1);
        assertThat(v.fallback()).isTrue();
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.events.of(PageDispatched.class)).singleElement().satisfies(e -> assertThat(e.fallback()).isTrue());
    }

    @Test
    void pushFailureSendsSmsAndVoice() {
        f.push.fails = true;
        PageView v = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.PUSH)));
        assertThat(channels(v)).containsExactly(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE);
    }

    @Test
    void aThrowingOrHangingChannelIsAFailureNotAnError() {
        f.push.throwing = new IllegalStateException("push gateway exploded");
        f.sms.latency = Duration.ofMillis(900);
        PageView v = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.PUSH, PageChannel.SMS)));
        assertThat(v.deliveries()).anySatisfy(d -> assertThat(d.error()).contains("IllegalStateException"));
        assertThat(v.deliveries()).anySatisfy(d -> assertThat(d.error()).isEqualTo("Timed out"));
        assertThat(v.deliveries().stream().filter(d -> d.channel() == PageChannel.VOICE)).singleElement()
                .satisfies(d -> assertThat(d.result()).isEqualTo(DeliveryStatus.OK));
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void slackBeingDownEntirelyIsSkippedAndSmsIsUsed() {
        f.slack.available = false;
        PageView v = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.SLACK, PageChannel.SMS)));
        assertThat(f.slack.calls).isEmpty();
        assertThat(channels(v)).containsExactly(PageChannel.SMS);
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(v.fallback()).isFalse();
    }

    @Test
    void anUnavailableDefaultChannelIsSkipped() {
        f.push.available = false;
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(f.push.calls).isEmpty();
        assertThat(channels(v)).containsExactly(PageChannel.SMS);
    }

    @Test
    void noChannelAvailableAtAllFailsThePage() {
        f.push.available = false;
        f.sms.available = false;
        f.voice.available = false;
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.deliveries()).isEmpty();
    }

    @Test
    void allRoutesFailingFailsTheServicePage() {
        f.pagerduty.failure = new IllegalStateException("down");
        f.sms.fails = true;
        f.voice.fails = true;
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.deliveries()).hasSize(2).allSatisfy(d -> assertThat(d.result()).isEqualTo(DeliveryStatus.FAILED));
    }

    @Test
    void aCachedOnCallWithoutPhoneFailsItsDeliveries() {
        f.pagerduty.responders = List.of(named("Nick", "nick@example.test"));
        f.oncall.forService(f.w.svcPd);
        f.pagerduty.latency = Duration.ofMillis(900);
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.deliveries()).hasSize(2).allSatisfy(d -> assertThat(d.result()).isEqualTo(DeliveryStatus.FAILED));
    }

    @Test
    void serviceWithoutToolGoesDirectToTheOwningTeamContacts() {
        PageView v = page(PageTarget.service(f.w.svcNone));
        assertThat(v.route()).isEqualTo(PageRoute.DIRECT);
        assertThat(v.recipients()).extracting(r -> r.userId()).containsExactly(f.w.bob);
        assertThat(f.pagerduty.triggers).isEmpty();
    }

    @Test
    void disconnectedToolGoesDirect() {
        f.pagerduty.connected = false;
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.route()).isEqualTo(PageRoute.DIRECT);
        assertThat(v.recipients()).extracting(r -> r.userId()).containsExactly(f.w.bob);
    }

    @Test
    void brokenReferenceGoesDirectToTheOwningTeam() {
        f.pagerduty.unknownRefs.add("broken-ref");
        PageView v = page(PageTarget.service(f.w.svcBroken));
        assertThat(v.route()).isEqualTo(PageRoute.DIRECT);
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(v.recipients()).extracting(r -> r.userId()).containsExactly(f.w.carol);
    }
}
