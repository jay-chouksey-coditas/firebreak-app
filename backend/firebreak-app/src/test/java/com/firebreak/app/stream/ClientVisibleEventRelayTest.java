package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.admin.api.events.SeatlessParticipationRecorded;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-APP-STR-005, 006 (relay part), FAN-020: what is relayed, to which topics, once. */
class ClientVisibleEventRelayTest {

    record OrgLevel(UUID eventId, OrgId orgId, Instant occurredAt) implements PushedToClients {}

    record InIncident(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)
            implements PushedToClients, IncidentEvent {}

    record NotMarked(UUID eventId, OrgId orgId, Instant occurredAt) implements DomainEvent {}

    private final List<PushMessage> published = new ArrayList<>();
    private final ClientVisibleEventRelay relay = new ClientVisibleEventRelay(new PushBroker() {
        @Override
        public void publish(PushMessage message) {
            published.add(message);
        }

        @Override
        public void subscribe(java.util.function.Consumer<PushMessage> localDelivery) {}
    });

    private final OrgId org = new OrgId(UUID.randomUUID());

    @Test
    void anOrgLevelEventGoesToTheOrgTopicOnly() {
        UUID id = UUID.randomUUID();

        relay.on(new OrgLevel(id, org, Instant.now()));

        assertThat(published).singleElement().satisfies(m -> {
            assertThat(m.eventId()).isEqualTo(id);
            assertThat(m.topic()).isEqualTo(Topic.org(org.value()));
            assertThat(m.incidentId()).isNull();
            assertThat(m.eventType()).isEqualTo("OrgLevel");
        });
    }

    @Test
    void anIncidentEventGoesToItsIncidentTopicAndTaggedToTheOrgTopic() {
        IncidentId incident = new IncidentId(UUID.randomUUID());

        relay.on(new InIncident(UUID.randomUUID(), org, Instant.now(), incident, new Actor.SystemActor("test")));

        assertThat(published).extracting(PushMessage::topic)
                .containsExactly(Topic.incident(incident.value()), Topic.org(org.value()));
        assertThat(published).allSatisfy(m -> {
            assertThat(m.incidentId()).isEqualTo(incident.value());
            assertThat(m.payloadRef()).isEqualTo("/api/v1/incidents/" + incident.value());
        });
    }

    @Test
    void unmarkedAuditAndSeatlessEventsAreNeverRelayed() {
        relay.relay(new NotMarked(UUID.randomUUID(), org, Instant.now()));
        relay.relay(new AuditEvent(UUID.randomUUID(), org, new Actor.SystemActor("test"), "Thing", "1",
                AuditEvent.Action.CREATED, null, "{}", Instant.now()));
        relay.relay(new SeatlessParticipationRecorded(UUID.randomUUID(), org, Instant.now(), new UserId(UUID.randomUUID()),
                new IncidentId(UUID.randomUUID()), Instant.now(), false));
        relay.relay("not even an event");

        assertThat(published).isEmpty();
    }

    @Test
    void aRedeliveredEventIsRelayedOnce() {
        OrgLevel event = new OrgLevel(UUID.randomUUID(), org, Instant.now());

        relay.on(event);
        relay.on(event);

        assertThat(published).hasSize(1);
    }

    @Test
    void aFailingBrokerDoesNotFailTheCaller() {
        ClientVisibleEventRelay failing = new ClientVisibleEventRelay(new PushBroker() {
            @Override
            public void publish(PushMessage message) {
                throw new IllegalStateException("broker down");
            }

            @Override
            public void subscribe(java.util.function.Consumer<PushMessage> localDelivery) {}
        });

        failing.on(new OrgLevel(UUID.randomUUID(), org, Instant.now()));
    }
}
