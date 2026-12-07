package com.firebreak.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.AuditEvent;
import com.firebreak.common.IncidentEvent;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.events.PageAcknowledged;
import com.firebreak.people.api.events.PageCancelled;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.api.events.PageTriggered;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.ParticipantLeft;
import com.firebreak.people.api.events.RoleAssigned;
import com.firebreak.people.api.events.RoleHandedOver;
import com.firebreak.people.api.events.RoleUnassigned;
import com.firebreak.people.api.RoleAssignmentKind;
import com.firebreak.people.testsupport.PeopleFixture;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * TC-PPL-EVT-001..016, LOAD-003. Each published event keeps the shape recorded under {@code event-snapshots/}; timeline and
 * reporting compile against these. A deliberate change is recorded by running with {@code -Dpeople.updateSnapshots=true}.
 */
class EventContractTest {

    private static String shape(Class<?> type) {
        return java.util.Arrays.stream(type.getRecordComponents())
                .map((RecordComponent c) -> c.getName() + ": " + c.getGenericType().getTypeName())
                .collect(Collectors.joining("\n", type.getSimpleName() + "\n", "\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RoleAssigned", "RoleHandedOver", "RoleUnassigned", "ParticipantJoined", "ParticipantLeft", "PageTriggered",
            "PageDispatched", "PageAcknowledged", "PageUnacknowledged", "PageFailed", "PageCancelled"})
    void eventShapeMatchesTheCommittedSnapshot(String name) throws Exception {
        Class<?> type = Class.forName("com.firebreak.people.api.events." + name);
        assertThat(IncidentEvent.class).isAssignableFrom(type);
        String actual = shape(type);
        if (Boolean.getBoolean("people.updateSnapshots")) {
            Path dir = Path.of("src/test/resources/event-snapshots");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".txt"), actual, StandardCharsets.UTF_8);
        }
        try (InputStream in = EventContractTest.class.getResourceAsStream("/event-snapshots/" + name + ".txt")) {
            assertThat(in).as("snapshot for " + name + " (run once with -Dpeople.updateSnapshots=true)").isNotNull();
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(actual);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private PeopleFixture fixture() {
        PeopleFixture f = new PeopleFixture();
        f.w.as(f.w.alice);
        return f;
    }

    @Test
    void roleEventsCarryTheirFieldsAndAUniqueEnvelope() {
        PeopleFixture f = fixture();
        var scribe = f.roles.requireKey(f.w.orgA, "SCRIBE").id();
        f.assignments.assign(f.w.inc1, scribe, f.w.bob, "first");
        f.assignments.assign(f.w.inc1, scribe, f.w.carol, null);
        f.assignments.handOver(f.w.inc1, scribe, f.w.dan, "shift over");
        f.assignments.unassign(f.w.inc1, scribe);

        List<RoleAssigned> assigned = f.events.of(RoleAssigned.class);
        assertThat(assigned).hasSize(2);
        assertThat(assigned.get(0)).satisfies(e -> {
            assertThat(e.roleKey()).isEqualTo("SCRIBE");
            assertThat(e.userId()).isEqualTo(f.w.bob);
            assertThat(e.previousUserId()).isNull();
            assertThat(e.kind()).isEqualTo(RoleAssignmentKind.ASSIGNED);
            assertThat(e.note()).isEqualTo("first");
            assertThat(e.orgId()).isEqualTo(f.w.orgA);
            assertThat(e.incidentId()).isEqualTo(f.w.inc1);
            assertThat(e.occurredAt()).isNotNull();
        });
        assertThat(assigned.get(1).previousUserId()).isEqualTo(f.w.bob);
        assertThat(assigned.get(1).kind()).isEqualTo(RoleAssignmentKind.REASSIGNED);
        RoleHandedOver handed = f.events.of(RoleHandedOver.class).get(0);
        assertThat(handed.fromUserId()).isEqualTo(f.w.carol);
        assertThat(handed.toUserId()).isEqualTo(f.w.dan);
        assertThat(handed.note()).isEqualTo("shift over");
        assertThat(handed.shiftHandoverId()).isNull();
        RoleUnassigned un = f.events.of(RoleUnassigned.class).get(0);
        assertThat(un.userId()).isEqualTo(f.w.dan);
        assertThat(un.roleKey()).isEqualTo("SCRIBE");

        Set<UUID> ids = new HashSet<>();
        f.events.all().stream().filter(IncidentEvent.class::isInstance).map(IncidentEvent.class::cast).forEach(e -> {
            assertThat(e.eventId()).isNotNull();
            assertThat(e.orgId()).isEqualTo(f.w.orgA);
            assertThat(ids.add(e.eventId())).as("unique eventId").isTrue();
        });
    }

    @Test
    void participantEventsCarrySourceSeatlessAndActiveDuration() {
        PeopleFixture f = fixture();
        f.w.as(f.w.bob);
        f.participants.join(f.w.inc1, f.w.bob, com.firebreak.people.api.JoinSource.SELF);
        f.clock.advance(Duration.ofMinutes(90));
        f.participants.leave(f.w.inc1, f.w.bob);
        ParticipantJoined joined = f.events.of(ParticipantJoined.class).get(0);
        assertThat(joined.userId()).isEqualTo(f.w.bob);
        assertThat(joined.joinSource()).isEqualTo(com.firebreak.people.api.JoinSource.SELF);
        assertThat(joined.seatless()).isFalse();
        ParticipantLeft left = f.events.of(ParticipantLeft.class).get(0);
        assertThat(left.leaveReason()).isEqualTo(LeaveReason.LEFT);
        assertThat(left.activeDuration()).isEqualTo(Duration.ofMinutes(90));
    }

    @Test
    void pageEventsFollowTheTriggeredDispatchedAcknowledgedOrderWithReportingFields() {
        PeopleFixture f = fixture();
        f.clock.set(PeopleFixture.T0);
        PageView p = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        f.clock.advance(Duration.ofSeconds(30));
        f.w.as(f.w.bob);
        f.paging.acknowledge(p.id(), f.w.bob, AckSource.WEB);
        List<Object> pageEvents = f.events.all().stream()
                .filter(e -> e instanceof PageTriggered || e instanceof PageDispatched || e instanceof PageAcknowledged).toList();
        assertThat(pageEvents).hasSize(3);
        assertThat(pageEvents.get(0)).isInstanceOf(PageTriggered.class);
        assertThat(pageEvents.get(1)).isInstanceOf(PageDispatched.class);
        assertThat(pageEvents.get(2)).isInstanceOf(PageAcknowledged.class);
        PageTriggered t = (PageTriggered) pageEvents.get(0);
        assertThat(t.pageId()).isEqualTo(p.id());
        assertThat(t.targetId()).isEqualTo(f.w.bob.value());
        assertThat(t.reason()).isEqualTo(com.firebreak.people.api.PageReason.MANUAL);
        PageDispatched d = (PageDispatched) pageEvents.get(1);
        assertThat(d.route()).isEqualTo(PageRoute.DIRECT);
        assertThat(d.channels()).isNotEmpty();
        assertThat(d.fallback()).isFalse();
        assertThat(d.dispatchLatencyMs()).isGreaterThanOrEqualTo(0);
        PageAcknowledged a = (PageAcknowledged) pageEvents.get(2);
        assertThat(a.acknowledgedBy()).isEqualTo(f.w.bob);
        assertThat(a.ackSource()).isEqualTo(AckSource.WEB);
        assertThat(a.ackAt()).isEqualTo(PeopleFixture.T0.plusSeconds(30));
        // a second acknowledgement publishes nothing more
        f.paging.acknowledge(p.id(), f.w.bob, AckSource.WEB);
        assertThat(f.events.of(PageAcknowledged.class)).hasSize(1);
    }

    @Test
    void cancelledPageCarriesTheReason() {
        PeopleFixture f = fixture();
        PageView p = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        f.paging.cancel(p.id());
        PageCancelled c = f.events.of(PageCancelled.class).get(0);
        assertThat(c.pageId()).isEqualTo(p.id());
        assertThat(c.reason()).isNotBlank();
    }

    @Test
    void roleDefinitionAndSettingsChangesPublishAuditEventsOnly() {
        PeopleFixture f = fixture();
        f.roles.create(f.w.orgA, new com.firebreak.people.api.NewRoleDefinition("Liaison", null, null));
        f.settings.update(f.w.orgA, new com.firebreak.people.api.PeopleSettings(List.of(com.firebreak.people.api.PageChannel.SMS), Duration.ofMinutes(2), null));
        assertThat(f.events.all()).isNotEmpty().allMatch(e -> e instanceof AuditEvent);
    }

    @Test
    void rejectedRequestsPublishNothing() {
        PeopleFixture f = fixture();
        var scribe = f.roles.requireKey(f.w.orgA, "SCRIBE").id();
        var ic = f.roles.requireKey(f.w.orgA, "IC").id();
        f.assignments.assign(f.w.inc1, ic, f.w.alice, null);
        f.events.clear();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.assignments.unassign(f.w.inc1, ic)).isInstanceOf(com.firebreak.common.ConflictException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, scribe, f.w.bob, "n"))
                .isInstanceOf(com.firebreak.common.ConflictException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, ic, f.w.bob, null))
                .isInstanceOf(com.firebreak.common.ValidationException.class);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void toolPagesCarryTheToolInTheDispatchedEvent() {
        PeopleFixture f = fixture();
        f.pagerduty.responders = List.of(new OnCallResponder(null, "Carol", "carol@example.test", 1, null));
        f.paging.page(f.w.inc1, PageTarget.service(f.w.svcPd), PageOptions.none());
        PageDispatched d = f.events.of(PageDispatched.class).get(0);
        assertThat(d.route()).isEqualTo(PageRoute.ON_CALL_TOOL);
        assertThat(d.tool()).isEqualTo(com.firebreak.people.api.OnCallTool.PAGERDUTY);
    }
}
