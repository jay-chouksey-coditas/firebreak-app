package com.firebreak.people.internal.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-SET-001..003, 020..025, 030..033. */
class PeopleSettingsServiceTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private static PeopleSettings s(List<PageChannel> channels, Duration timeout, Duration fatigue) {
        return new PeopleSettings(channels, timeout, fatigue);
    }

    @Test
    void newOrgDefaults() {
        f.w.as(f.w.bob);
        PeopleSettings d = f.settings.get(f.w.orgA);
        assertThat(d.defaultDirectChannels()).containsExactly(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE);
        assertThat(d.directAckTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(d.fatigueThreshold()).isNull();
    }

    @Test
    void adminUpdatesAndAuditsBeforeAndAfter() {
        PeopleSettings updated = f.settings.update(f.w.orgA, s(List.of(PageChannel.SMS, PageChannel.VOICE), Duration.ofMinutes(2), Duration.ofHours(4)));
        assertThat(f.settings.get(f.w.orgA)).isEqualTo(updated);
        assertThat(f.events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.entityType()).isEqualTo("PeopleSettings");
            assertThat(a.action()).isEqualTo(AuditEvent.Action.UPDATED);
            assertThat(a.before()).contains("PUSH").contains("PT5M");
            assertThat(a.after()).contains("SMS").contains("PT2M").contains("PT4H");
        });
        assertThat(f.events.of(IncidentEvent.class)).isEmpty();
        // switching fatigue off again writes null
        f.settings.update(f.w.orgA, s(List.of(PageChannel.SMS), Duration.ofMinutes(2), null));
        assertThat(f.settings.get(f.w.orgA).fatigueThreshold()).isNull();
        assertThat(f.events.of(AuditEvent.class)).hasSize(2);
    }

    @Test
    void responderCannotUpdateAndViewerCannotRead() {
        f.w.as(f.w.bob);
        assertThatThrownBy(() -> f.settings.update(f.w.orgA, PeopleSettings.defaults())).isInstanceOf(ForbiddenException.class);
        f.w.as(f.w.vera);
        assertThatThrownBy(() -> f.settings.get(f.w.orgA)).isInstanceOf(ForbiddenException.class);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void invalidValuesAreRejectedAndNothingIsWritten() {
        List<PageChannel> ok = List.of(PageChannel.SMS);
        assertInvalid(s(List.of(PageChannel.SMS, PageChannel.SMS), Duration.ofMinutes(5), null), "duplicates");
        // TOOL is a PageChannel but never a direct channel; EMAIL does not exist as a PageChannel at all
        assertInvalid(s(List.of(PageChannel.TOOL), Duration.ofMinutes(5), null), "allowed");
        assertInvalid(s(ok, Duration.ZERO, null), "directAckTimeout");
        assertInvalid(s(ok, Duration.ofMinutes(-1), null), "directAckTimeout");
        assertInvalid(s(ok, Duration.ofSeconds(29), null), "directAckTimeout");
        assertInvalid(s(ok, Duration.ofHours(24), null), "directAckTimeout");
        assertInvalid(s(ok, Duration.ofMinutes(5), Duration.ofMinutes(-5)), "fatigueThreshold");
        assertInvalid(s(ok, Duration.ofMinutes(5), Duration.ofMinutes(14)), "fatigueThreshold");
        assertInvalid(s(List.of(), Duration.ofMinutes(5), null), "empty");
        assertInvalid(s(ok, null, null), "directAckTimeout");
        assertThatThrownBy(() -> f.settings.update(f.w.orgA, null)).isInstanceOf(ValidationException.class);
        assertThat(f.events.all()).isEmpty();
        assertThat(f.settings.get(f.w.orgA)).isEqualTo(PeopleSettings.defaults());
    }

    private void assertInvalid(PeopleSettings bad, String mentions) {
        assertThatThrownBy(() -> f.settings.update(f.w.orgA, bad)).isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).details()).anyMatch(d -> d.contains(mentions)));
    }

    @Test
    void boundaryValuesAreAccepted() {
        assertThat(f.settings.update(f.w.orgA, s(List.of(PageChannel.PUSH, PageChannel.SLACK, PageChannel.SMS, PageChannel.VOICE),
                Duration.ofSeconds(30), Duration.ofMinutes(15))).directAckTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(f.settings.update(f.w.orgA, s(List.of(PageChannel.VOICE), Duration.ofHours(1), null)).directAckTimeout())
                .isEqualTo(Duration.ofHours(1));
    }

    @Test
    void settingsAreIsolatedPerOrg() {
        f.settings.update(f.w.orgA, s(List.of(PageChannel.VOICE), Duration.ofMinutes(10), null));
        assertThat(f.settings.current(f.w.orgB)).isEqualTo(PeopleSettings.defaults());
        assertThat(f.settings.current(f.w.orgA).directAckTimeout()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void concurrentUpdatesAreBothAuditedAndOneWins() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int minutes : new int[] {2, 3}) {
            fs.add(pool.submit(() -> {
                go.await();
                f.settings.update(f.w.orgA, s(List.of(PageChannel.SMS), Duration.ofMinutes(minutes), null));
                return null;
            }));
        }
        go.countDown();
        for (Future<?> x : fs) {
            x.get();
        }
        pool.shutdown();
        assertThat(f.events.of(AuditEvent.class)).hasSize(2);
        assertThat(f.settings.current(f.w.orgA).directAckTimeout()).isIn(Duration.ofMinutes(2), Duration.ofMinutes(3));
    }
}
