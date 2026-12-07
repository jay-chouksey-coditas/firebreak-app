package com.firebreak.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.api.spi.PageMessage;
import com.firebreak.people.internal.SpiTimeouts;
import com.firebreak.people.internal.paging.MicrometerPagingMetrics;
import com.firebreak.people.internal.port.IncidentPort.IncidentInfo;
import com.firebreak.people.testsupport.PeopleFixture;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * TC-PPL-NFR-002..004, 007, 009, 011, LOAD-003 at the level this module can test (virtual clock and stubs). Wall-clock load tests
 * (NFR-001, 005, 014) belong to the app-level test pass.
 */
class PagingNonFunctionalTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    @Test
    void productionSpiTimeoutIsThreeSeconds() {
        assertThat(SpiTimeouts.DEFAULT).isEqualTo(Duration.ofSeconds(3));
        assertThat(new SpiTimeouts().timeout()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void aHangingSpiCallIsAbortedAtTheTimeout() {
        SpiTimeouts t = new SpiTimeouts(Duration.ofMillis(400));
        long start = System.nanoTime();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> t.call(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "never";
        })).isInstanceOf(SpiTimeouts.TimedOut.class);
        long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertThat(elapsedMs).isBetween(350L, 1500L);
    }

    @Test
    void everyToolFailureFallsBackToDirectWithinTheBudget() {
        f.pagerduty.failure = new IllegalStateException("down");
        f.opsgenie.failure = new IllegalStateException("down");
        f.grafana.failure = new IllegalStateException("down");
        List<PageView> pages = new ArrayList<>();
        for (var svc : List.of(f.w.svcPd, f.w.svcOg, f.w.svcGr)) {
            pages.add(f.paging.page(f.w.inc1, PageTarget.service(svc), PageOptions.none()));
        }
        assertThat(pages).allSatisfy(p -> {
            assertThat(p.state()).isEqualTo(PageState.DISPATCHED);
            assertThat(p.fallback()).isTrue();
            assertThat(p.route()).isEqualTo(PageRoute.FALLBACK_DIRECT);
        });
        assertThat(f.events.of(PageDispatched.class)).allSatisfy(e -> {
            assertThat(e.fallback()).isTrue();
            assertThat(e.dispatchLatencyMs()).isLessThanOrEqualTo(10_000);
        });
    }

    @Test
    void dispatchLatencyMetricIsRecordedPerPageWithRouteTag() {
        MeterRegistry registry = new SimpleMeterRegistry();
        var beans = new StaticListableBeanFactory(java.util.Map.of("registry", registry));
        var metrics = new MicrometerPagingMetrics(beans.getBeanProvider(MeterRegistry.class));
        metrics.dispatched(PageRoute.ON_CALL_TOOL, false, Duration.ofMillis(300));
        metrics.dispatched(PageRoute.ON_CALL_TOOL, false, Duration.ofSeconds(12));
        metrics.dispatched(PageRoute.DIRECT, true, Duration.ofMillis(900));
        var tool = registry.find("paging.dispatch.latency").tag("route", "ON_CALL_TOOL").timer();
        assertThat(tool).isNotNull();
        assertThat(tool.count()).isEqualTo(2);
        // the p99 alert rule at 10 s fires on this: the slowest observation is above the budget
        assertThat(tool.max(java.util.concurrent.TimeUnit.SECONDS)).isGreaterThan(10.0);
        assertThat(registry.find("paging.dispatch.latency").tag("route", "DIRECT").tag("fallback", "true").timer().count()).isEqualTo(1);
    }

    @Test
    void fixtureRecordsALatencyPerDispatch() {
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        assertThat(f.dispatches).hasSize(2);
        assertThat(f.dispatches).allSatisfy(d -> assertThat(d.latency()).isLessThanOrEqualTo(Duration.ofSeconds(10)));
    }

    @Test
    void onCallCacheLimitsProviderCallsToOnePerServicePerMinute() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        for (int i = 0; i < 200; i++) {
            f.oncall.forService(f.w.svcPd);
        }
        assertThat(f.pagerduty.lookups.get()).isEqualTo(1);
        f.clock.advance(Duration.ofSeconds(61));
        for (int i = 0; i < 200; i++) {
            f.oncall.forService(f.w.svcPd);
        }
        assertThat(f.pagerduty.lookups.get()).isEqualTo(2);
    }

    @Test
    void pagingWorksWithoutSlackAndWithItsChannelUnavailable() {
        f.slack.available = false;
        PageView person = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
        PageView service = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        assertThat(person.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(service.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.slack.calls).isEmpty();
    }

    @Test
    void noRestrictedTitleEverLeavesInAnyOutboundMessage() {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            String token = "TITLE-TOKEN-" + UUID.randomUUID();
            tokens.add(token);
            var id = new com.firebreak.common.IncidentId(UUID.randomUUID());
            f.w.incidents.add(new IncidentInfo(id, f.w.orgA, 100L + i, token, "SEV1", true, false, Set.of(f.w.svcPd)), f.w.alice, f.w.bob);
            f.pagerduty.responders = List.of(named("Carol", "carol@example.test"));
            f.paging.page(id, PageTarget.service(f.w.svcPd), new PageOptions("custom text for " + token, null));
            f.paging.page(id, PageTarget.person(f.w.bob), new PageOptions("custom text for " + token, null));
        }
        List<PageMessage> out = new ArrayList<>();
        f.pagerduty.triggers.forEach(t -> out.add(t.message()));
        for (var ch : List.of(f.push, f.sms, f.voice, f.slack)) {
            ch.calls.forEach(c -> out.add(c.message()));
        }
        assertThat(out).hasSize(200);
        for (PageMessage m : out) {
            assertThat(m.title()).isNull();
            for (String token : tokens) {
                assertThat(m.text()).doesNotContain(token);
            }
        }
    }

    @Test
    void pageEventsCarryWhatReportingNeeds() {
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        var e = f.events.of(PageDispatched.class).get(0);
        assertThat(e.occurredAt()).isNotNull();
        assertThat(e.pageId()).isNotNull();
        assertThat(e.actor()).isNotNull();
    }
}
