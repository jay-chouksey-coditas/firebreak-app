package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.api.events.PageAcknowledged;
import com.firebreak.people.api.events.PageCancelled;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.api.events.PageFailed;
import com.firebreak.people.api.events.PageTriggered;
import com.firebreak.people.api.spi.PageMessage;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-PAGE-001..004, 006..009, 016, 017, 019, 020, 030..039, 050..054, 057..062; FALLBACK-035 (ordering), EVT-007/008/019/029. */
class PagingServiceTest {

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

    @Test
    void serviceIsPagedThroughItsTool() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        PageView v = f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), new PageOptions("DB down", null));
        assertThat(v.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(v.tool()).isEqualTo(OnCallTool.PAGERDUTY);
        assertThat(v.providerRef()).isEqualTo("pagerduty-1");
        assertThat(v.reason()).isEqualTo(PageReason.MANUAL);
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(v.dispatchedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(v.fallback()).isFalse();
        assertThat(v.recipients()).singleElement().satisfies(r -> assertThat(r.userId()).isEqualTo(f.w.bob));
        assertThat(f.pagerduty.triggers).singleElement().satisfies(t -> {
            assertThat(t.ref().externalId()).isEqualTo("pd-ext");
            assertThat(t.message().text()).contains("DB down").contains("INC-1").contains("SEV2");
        });
        assertThat(f.events.of(PageTriggered.class)).singleElement().satisfies(e -> {
            assertThat(e.targetType()).isEqualTo(TargetType.SERVICE);
            assertThat(e.reason()).isEqualTo(PageReason.MANUAL);
            assertThat(e.actor()).isEqualTo(f.caller.actor());
        });
        assertThat(f.events.of(PageDispatched.class)).singleElement().satisfies(e -> {
            assertThat(e.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
            assertThat(e.fallback()).isFalse();
            assertThat(e.dispatchLatencyMs()).isZero();
        });
        assertThat(f.dispatches).singleElement().satisfies(d -> assertThat(d.route()).isEqualTo(PageRoute.ON_CALL_TOOL));
        // the tool pages its own people: no direct channel is used
        assertThat(f.push.calls).isEmpty();
        assertThat(f.sms.calls).isEmpty();
    }

    @Test
    void teamIsPagedThroughItsTeamReference() {
        PageView v = page(PageTarget.team(f.w.teamPd));
        assertThat(v.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(f.pagerduty.triggers).singleElement().satisfies(t -> assertThat(t.ref().externalId()).isEqualTo("team-pd-ext"));
    }

    @Test
    void personIsPagedDirectOnTheFirstDefaultChannel() {
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(v.route()).isEqualTo(PageRoute.DIRECT);
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.push.calls).hasSize(1);
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.voice.calls).isEmpty();
        assertThat(v.deliveries()).singleElement().satisfies(d -> {
            assertThat(d.channel()).isEqualTo(PageChannel.PUSH);
            assertThat(d.recipient()).isEqualTo("Bob");
            assertThat(d.result()).isEqualTo(DeliveryStatus.OK);
            assertThat(d.attemptedAt()).isEqualTo(PeopleFixture.T0);
        });
        assertThat(f.events.of(PageDispatched.class)).singleElement().satisfies(e -> {
            assertThat(e.channels()).containsExactly(PageChannel.PUSH);
            assertThat(e.fallback()).isFalse();
        });
    }

    @Test
    void explicitChannelUsesTheContactOfThePerson() {
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.SMS)));
        assertThat(f.sms.calls).singleElement().satisfies(c -> {
            assertThat(c.to().userId()).isEqualTo(f.w.bob);
            assertThat(c.to().contact().type()).isEqualTo(ContactMethodType.PHONE_SMS);
            assertThat(c.to().contact().value()).isEqualTo("+4915000000002");
            assertThat(c.link().url()).startsWith("https://firebreak.test/api/v1/pages/").contains("/ack?token=");
        });
        assertThat(f.push.calls).isEmpty();
    }

    @Test
    void pushReceivesTheUserNotAContact() {
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.PUSH)));
        assertThat(f.push.calls).singleElement().satisfies(c -> {
            assertThat(c.to().userId()).isEqualTo(f.w.bob);
            assertThat(c.to().contact()).isNull();
        });
    }

    @Test
    void theAckLinkOfEveryRecipientVerifiesForThatRecipientOnly() {
        PageView v = page(PageTarget.person(f.w.bob));
        var link = f.push.calls.get(0).link();
        var claims = f.tokens.verify(link.token());
        assertThat(claims.page()).isEqualTo(v.id());
        assertThat(claims.user()).isEqualTo(f.w.bob);
    }

    @Test
    void pagedPersonBecomesMemberAndGetsPagedParticipation() {
        f.paging.page(f.w.incR, PageTarget.person(f.w.carol), PageOptions.none());
        assertThat(f.w.incidents.memberCalls).anySatisfy(c -> {
            assertThat(c.user()).isEqualTo(f.w.carol);
            assertThat(c.incident()).isEqualTo(f.w.incR);
        });
        assertThat(f.w.paged.grants).singleElement().satisfies(g -> {
            assertThat(g.user()).isEqualTo(f.w.carol);
            assertThat(g.incident()).isEqualTo(f.w.incR);
            assertThat(g.at()).isEqualTo(PeopleFixture.T0);
        });
        assertThat(f.w.incidents.membersOf(f.w.incR)).contains(f.w.carol);
    }

    @Test
    void listShowsPagesOfTheIncidentWithStateRouteRecipientsAndDeliveries() {
        page(PageTarget.person(f.w.bob));
        f.clock.advance(Duration.ofSeconds(1));
        page(PageTarget.service(f.w.svcPd));
        f.clock.advance(Duration.ofSeconds(1));
        page(PageTarget.person(f.w.carol));
        f.w.incidents.add(new com.firebreak.people.internal.port.IncidentPort.IncidentInfo(f.w.incB, f.w.orgA, 9L, "x", "SEV3", false, false,
                java.util.Set.of()));
        List<PageView> list = f.paging.list(f.w.inc1);
        assertThat(list).hasSize(3);
        assertThat(list.get(0).route()).isEqualTo(PageRoute.DIRECT);
        assertThat(list.get(0).deliveries()).hasSize(1);
        assertThat(list.get(1).route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(list).allSatisfy(p -> assertThat(p.incidentId()).isEqualTo(f.w.inc1));
        assertThat(f.paging.list(f.w.incB)).isEmpty();
        f.w.as(f.w.vera);
        assertThat(f.paging.list(f.w.inc1)).hasSize(3);
        f.w.as(f.w.dan);
        assertThatThrownBy(() -> f.paging.list(f.w.incR)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void cancelResolvesTheToolPage() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        PageView v = page(PageTarget.service(f.w.svcPd));
        f.paging.cancel(v.id());
        PageView after = f.paging.list(f.w.inc1).get(0);
        assertThat(after.state()).isEqualTo(PageState.CANCELLED);
        assertThat(after.endedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(f.pagerduty.resolved).containsExactly("pagerduty-1");
        assertThat(f.events.of(PageCancelled.class)).singleElement().satisfies(e -> assertThat(e.pageId()).isEqualTo(v.id()));
        assertThatThrownBy(() -> f.paging.cancel(v.id())).isInstanceOf(ConflictException.class);
    }

    @Test
    void aFailingResolveDoesNotKeepThePageOpen() {
        PageView v = page(PageTarget.service(f.w.svcPd));
        f.pagerduty.resolveFailure = new IllegalStateException("tool is down");
        f.paging.cancel(v.id());
        assertThat(f.paging.list(f.w.inc1).get(0).state()).isEqualTo(PageState.CANCELLED);
    }

    @Test
    void cancelBeforeDispatchStopsTheDispatch() {
        f.executor.paused = true;
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.state()).isEqualTo(PageState.TRIGGERED);
        assertThat(v.route()).isNull();
        f.paging.cancel(v.id());
        f.executor.resume();
        assertThat(f.paging.list(f.w.inc1).get(0).state()).isEqualTo(PageState.CANCELLED);
        assertThat(f.pagerduty.triggers).isEmpty();
        assertThat(f.events.of(PageDispatched.class)).isEmpty();
        assertThat(f.events.of(PageCancelled.class)).hasSize(1);
    }

    @Test
    void restrictedIncidentMessageCarriesNoTitleAndNoCustomText() {
        f.paging.page(f.w.incR, PageTarget.person(f.w.carol), new PageOptions("The CEO is leaking things", List.of(PageChannel.SMS)));
        PageMessage m = f.sms.calls.get(0).message();
        assertThat(m.title()).isNull();
        assertThat(m.incidentNumber()).isEqualTo(2L);
        assertThat(m.severity()).isEqualTo("SEV1");
        assertThat(m.text()).contains("INC-2").contains("SEV1").doesNotContain(PeopleFixture_SECRET()).doesNotContain("CEO");
        // the title is not stored with the page either, so it cannot leak into a view, an event or an audit entry
        assertThat(f.jdbc.sql("select count(*) from people_page where title is not null or message is not null").query(Integer.class).single()).isZero();
        f.pagerduty.responders = List.of();
        f.paging.page(f.w.incR, PageTarget.service(f.w.svcPd), new PageOptions("secret detail", null));
        assertThat(f.pagerduty.triggers.get(0).message().title()).isNull();
        assertThat(f.pagerduty.triggers.get(0).message().text()).doesNotContain(PeopleFixture_SECRET()).doesNotContain("secret detail");
        assertThat(f.events.all().toString()).doesNotContain(PeopleFixture_SECRET());
    }

    private static String PeopleFixture_SECRET() {
        return com.firebreak.people.testsupport.Fixtures.World.SECRET_TITLE;
    }

    @Test
    void openIncidentMessageHasTitleSeverityAndCustomText() {
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions("Please join", List.of(PageChannel.SMS)));
        PageMessage m = f.sms.calls.get(0).message();
        assertThat(m.title()).isEqualTo("Checkout latency");
        assertThat(m.text()).contains("Checkout latency").contains("Please join");
    }

    @Test
    void severityIsSnapshottedAndTheTriggeringActorRecorded() {
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(v.severity()).isEqualTo("SEV2");
        assertThat(f.jdbc.sql("select triggered_by from people_page where id = ?").param(v.id().value()).query(String.class).single())
                .isEqualTo("USER:" + f.w.alice.value());
        assertThat(v.triggeredAt()).isEqualTo(PeopleFixture.T0);
    }

    @Test
    void creationAndDispatchAreAudited() {
        PageView v = page(PageTarget.person(f.w.bob));
        List<AuditEvent> audits = f.events.of(AuditEvent.class);
        assertThat(audits).hasSize(2);
        assertThat(audits.get(0).entityType()).isEqualTo("Page");
        assertThat(audits.get(0).entityId()).isEqualTo(v.id().value().toString());
        assertThat(audits.get(0).action()).isEqualTo(AuditEvent.Action.CREATED);
        assertThat(audits.get(1).action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(audits.get(1).after()).contains("Bob").contains("DISPATCHED");
    }

    @Test
    void viewerWithoutPagedAccessCannotPage() {
        f.w.as(f.w.vera);
        assertThatThrownBy(() -> page(PageTarget.person(f.w.bob))).isInstanceOf(ForbiddenException.class);
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.push.calls).isEmpty();
        assertThat(f.jdbc.sql("select count(*) from people_page").query(Integer.class).single()).isZero();
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void invalidTargetsAndChannelsAreRejectedWithoutSideEffects() {
        assertThatThrownBy(() -> page(PageTarget.person(new UserId(UUID.randomUUID())))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> page(PageTarget.person(f.w.zoe))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> page(PageTarget.service(new com.firebreak.common.ServiceId(UUID.randomUUID())))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> page(PageTarget.team(new com.firebreak.common.TeamId(UUID.randomUUID())))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> page(PageTarget.person(f.w.rita))).isInstanceOf(ValidationException.class).hasMessageContaining("Request");
        assertThatThrownBy(() -> f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.TOOL))))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of())))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(null, List.of(PageChannel.SMS, PageChannel.SMS))))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions("x".repeat(8001), null)))
                .isInstanceOf(ValidationException.class);
        assertThat(f.jdbc.sql("select count(*) from people_page").query(Integer.class).single()).isZero();
        assertThat(f.push.calls).isEmpty();
        assertThat(f.pagerduty.triggers).isEmpty();
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void otherOrganisationsIncidentsAreNotFoundAndEndedIncidentsConflict() {
        assertThatThrownBy(() -> f.paging.page(f.w.incB, PageTarget.person(f.w.bob), PageOptions.none())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.paging.page(f.w.incRes, PageTarget.person(f.w.bob), PageOptions.none())).isInstanceOf(ConflictException.class);
        f.w.as(f.w.dan);
        assertThatThrownBy(() -> f.paging.page(f.w.incR, PageTarget.person(f.w.bob), PageOptions.none())).isInstanceOf(NotFoundException.class);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void cancelNeedsEditRightsAndAnExistingPageOfTheOrganisation() {
        PageView v = page(PageTarget.person(f.w.bob));
        f.w.as(f.w.vera);
        assertThatThrownBy(() -> f.paging.cancel(v.id())).isInstanceOf(ForbiddenException.class);
        f.w.as(f.w.orgB, f.w.zoe);
        assertThatThrownBy(() -> f.paging.cancel(v.id())).isInstanceOf(NotFoundException.class);
        f.w.as(f.w.alice);
        assertThatThrownBy(() -> f.paging.cancel(new com.firebreak.people.api.PageId(UUID.randomUUID()))).isInstanceOf(NotFoundException.class);
        assertThat(f.paging.list(f.w.inc1).get(0).state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void anAcknowledgedPageCannotBeCancelled() {
        PageView v = page(PageTarget.person(f.w.bob));
        f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
        assertThatThrownBy(() -> f.paging.cancel(v.id())).isInstanceOf(ConflictException.class);
        assertThat(f.paging.list(f.w.inc1).get(0).state()).isEqualTo(PageState.ACKNOWLEDGED);
    }

    @Test
    void everyChannelFailingFailsThePage() {
        f.push.fails = true;
        f.sms.fails = true;
        f.voice.fails = true;
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.endedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(v.deliveries()).extracting(d -> d.channel()).containsExactly(PageChannel.PUSH, PageChannel.SMS, PageChannel.VOICE);
        assertThat(v.deliveries()).allSatisfy(d -> {
            assertThat(d.result()).isEqualTo(DeliveryStatus.FAILED);
            assertThat(d.error()).isNotBlank();
        });
        assertThat(f.events.of(PageFailed.class)).singleElement().satisfies(e -> assertThat(e.reason()).isNotBlank());
        assertThat(f.events.of(PageDispatched.class)).isEmpty();
        assertThat(f.dispatches).isEmpty();
    }

    @Test
    void personWithoutContactMethodsFailsEachDelivery() {
        PageView v = f.paging.page(f.w.inc1, PageTarget.person(f.w.nick), new PageOptions(null, List.of(PageChannel.SMS, PageChannel.VOICE)));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.deliveries()).hasSize(2).allSatisfy(d -> {
            assertThat(d.result()).isEqualTo(DeliveryStatus.FAILED);
            assertThat(d.error()).contains("contact");
        });
        assertThat(f.sms.calls).isEmpty();
        assertThat(f.events.of(PageFailed.class)).hasSize(1);
    }

    @Test
    void teamWithoutAnyoneFailsWithNoRecipients() {
        PageView v = page(PageTarget.team(f.w.teamEmpty));
        assertThat(v.state()).isEqualTo(PageState.FAILED);
        assertThat(v.recipients()).isEmpty();
        assertThat(f.events.of(PageFailed.class)).singleElement().satisfies(e -> assertThat(e.reason()).contains("No recipients"));
    }

    @Test
    void manualPagesAreNeverDeduplicated() {
        PageView a = page(PageTarget.person(f.w.bob));
        f.clock.advance(Duration.ofSeconds(1));
        PageView b = page(PageTarget.person(f.w.bob));
        PageView c = page(PageTarget.person(f.w.bob));
        assertThat(List.of(a.id(), b.id(), c.id())).doesNotHaveDuplicates();
        assertThat(f.push.calls).hasSize(3);
    }

    @Test
    void callerMayPageThemselves() {
        f.w.as(f.w.bob);
        assertThat(page(PageTarget.person(f.w.bob)).state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void unicodeMessagesSurviveAndAreBoundedAt8000CodePoints() {
        String message = "サービス停止 🔥".repeat(1000);
        f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), new PageOptions(message, List.of(PageChannel.SMS)));
        assertThat(f.sms.calls.get(0).message().text()).contains(message);
        assertThat(f.jdbc.sql("select message from people_page").query(String.class).single()).isEqualTo(message);
    }

    @Test
    void pagedPersonWhoIsAlreadyParticipantGetsNoSecondSession() {
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, com.firebreak.people.api.JoinSource.SELF, f.caller.actor());
        PageView v = page(PageTarget.person(f.w.bob));
        f.w.as(f.w.bob);
        f.acks.acknowledge(v.id(), f.w.bob, AckSource.WEB);
        assertThat(f.participantRepo.sessions(f.w.inc1, f.w.bob)).hasSize(1);
    }

    @Test
    void concurrentCancelAndAckEndInExactlyOneTerminalState() throws Exception {
        for (int round = 0; round < 5; round++) {
            PageView v = page(PageTarget.person(f.w.bob));
            f.events.clear();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> fs = new ArrayList<>();
            fs.add(pool.submit(() -> {
                go.await();
                try {
                    f.paging.cancel(v.id());
                } catch (ConflictException e) {
                    // lost the race
                }
                return null;
            }));
            fs.add(pool.submit(() -> {
                go.await();
                try {
                    f.paging.acknowledge(v.id(), f.w.bob, AckSource.SMS);
                } catch (ConflictException e) {
                    // lost the race
                }
                return null;
            }));
            go.countDown();
            for (Future<?> x : fs) {
                x.get();
            }
            pool.shutdown();
            int acked = f.events.of(PageAcknowledged.class).size();
            int cancelled = f.events.of(PageCancelled.class).size();
            assertThat(acked + cancelled).isEqualTo(1);
            PageState state = f.pageRepo.find(v.id()).orElseThrow().state();
            assertThat(state).isEqualTo(acked == 1 ? PageState.ACKNOWLEDGED : PageState.CANCELLED);
        }
    }

    @Test
    void channelsAreIgnoredForTheToolRoute() {
        f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), new PageOptions(null, List.of(PageChannel.SMS)));
        assertThat(f.pagerduty.triggers).hasSize(1);
        assertThat(f.sms.calls).isEmpty();
    }

    @Test
    void aPageForAnIncidentOfAnotherOrganisationDoesNotLeakThroughTheRepository() {
        PageView v = page(PageTarget.person(f.w.bob));
        f.w.as(f.w.orgB, f.w.zoe);
        assertThat(f.paging.find(v.id())).isEmpty();
    }
}
