package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.app.AppIntegrationTest;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The live stream end to end on the in-memory broker (TC-APP-STR-001..003, 006, 010, 011, 014, 024, 025, 026-heartbeat;
 * FAN-020, FAN-022): real HTTP, real security chain, real after-commit event relay.
 */
@Import(StreamIntegrationTest.Visibility.class)
@TestPropertySource(properties = {"firebreak.stream.heartbeat=300ms", "firebreak.stream.queue-capacity=4096"})
class StreamIntegrationTest extends AppIntegrationTest {

    static final Set<UUID> VIEWABLE = ConcurrentHashMap.newKeySet();

    @TestConfiguration(proxyBeanMethods = false)
    static class Visibility {
        @Bean
        @Primary
        IncidentVisibility visibility() {
            return (org, actor, incident) -> VIEWABLE.contains(incident.value());
        }
    }

    record OrgLevel(UUID eventId, OrgId orgId, Instant occurredAt) implements PushedToClients {}

    record InIncident(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)
            implements PushedToClients, IncidentEvent {}

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    private void commit(Object event) {
        tx.executeWithoutResult(s -> publisher.publishEvent(event));
    }

    private static InIncident incidentEvent(TestOrg org, UUID incident) {
        return new InIncident(UUID.randomUUID(), org.org(), Instant.now(), new IncidentId(incident), new Actor.SystemActor("test"));
    }

    private SseTestClient open(String topics, String token) throws Exception {
        SseTestClient c = SseTestClient.open(port, "/api/v1/stream" + (topics == null ? "" : "?topics=" + topics), token);
        assertThat(c.status).isEqualTo(200);
        assertThat(c.awaitLine("event:resync", 3000)).as("resync on connect").isEqualTo("event:resync");
        assertThat(c.nextData(3000)).isEqualTo("{}");
        return c;
    }

    @Test
    void anonymousIsRefusedWithApiError() throws Exception {
        var r = get("/api/v1/stream");

        assertThat(r.status()).isEqualTo(401);
        assertThat(r.json(mapper).get("code").asString()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void malformedTopicsAre400() throws Exception {
        String token = sessionOf(signUpOrg());

        for (String bad : new String[] {"incident:", "foo:1", "incident:not-a-uuid"}) {
            var r = get("/api/v1/stream?topics=" + bad, token);
            assertThat(r.status()).as(bad).isEqualTo(400);
            assertThat(r.json(mapper).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void aViewerOfTheIncidentReceivesItsEventAfterCommit() throws Exception {
        TestOrg org = signUpOrg();
        UUID incident = UUID.randomUUID();
        VIEWABLE.add(incident);
        try (SseTestClient client = open("incident:" + incident, sessionOf(org))) {
            assertThat(client.contentType).startsWith("text/event-stream");
            InIncident event = incidentEvent(org, incident);

            commit(event);

            JsonNode data = mapper.readTree(client.nextData(2000));
            assertThat(data.get("eventId").asString()).isEqualTo(event.eventId().toString());
            assertThat(data.get("topic").asString()).isEqualTo("incident:" + incident);
            assertThat(data.get("type").asString()).isEqualTo("InIncident");
            assertThat(data.get("incidentId").asString()).isEqualTo(incident.toString());
            assertThat(data.has("actor")).as("no event content on the wire").isFalse();
        }
    }

    @Test
    void theOrgTopicDeliversOrgLevelEventsAndAnApiKeyCanStreamToo() throws Exception {
        TestOrg org = signUpOrg();
        try (SseTestClient client = open("org:" + org.org().value(), apiKeyOf(org, OrgRole.RESPONDER))) {
            OrgLevel event = new OrgLevel(UUID.randomUUID(), org.org(), Instant.now());

            commit(event);

            assertThat(mapper.readTree(client.nextData(2000)).get("eventId").asString()).isEqualTo(event.eventId().toString());
        }
    }

    @Test
    void noTopicsMeansMyOrganisation() throws Exception {
        TestOrg org = signUpOrg();
        try (SseTestClient client = open(null, sessionOf(org))) {
            commit(new OrgLevel(UUID.randomUUID(), org.org(), Instant.now()));

            assertThat(client.nextData(2000)).isNotNull();
        }
    }

    @Test
    void restrictedIncidentEventsNeverReachAnyoneWhoCannotViewThem() throws Exception {
        TestOrg org = signUpOrg();
        UUID standard = UUID.randomUUID();
        UUID restricted = UUID.randomUUID();
        VIEWABLE.add(standard);
        try (SseTestClient client = open("incident:" + restricted + ",incident:" + standard + ",org:" + org.org().value(),
                sessionOf(org))) {
            commit(incidentEvent(org, restricted)); // on both its incident topic and the org feed
            InIncident visible = incidentEvent(org, standard);
            commit(visible);

            JsonNode first = mapper.readTree(client.nextData(2000));
            assertThat(first.get("eventId").asString()).isEqualTo(visible.eventId().toString());
            assertThat(client.nextData(600)).as("no restricted event and no duplicate").isNull();
        }
    }

    @Test
    void anotherTenantNeverSeesYourEvents() throws Exception {
        TestOrg a = signUpOrg();
        TestOrg b = signUpOrg();
        try (SseTestClient spy = open("org:" + a.org().value(), sessionOf(b))) {
            commit(new OrgLevel(UUID.randomUUID(), a.org(), Instant.now()));

            assertThat(spy.nextData(600)).isNull();
        }
    }

    @Test
    void aRolledBackTransactionPushesNothing() throws Exception {
        TestOrg org = signUpOrg();
        try (SseTestClient client = open("org:" + org.org().value(), sessionOf(org))) {
            tx.executeWithoutResult(s -> {
                publisher.publishEvent(new OrgLevel(UUID.randomUUID(), org.org(), Instant.now()));
                s.setRollbackOnly();
            });
            OrgLevel sentinel = new OrgLevel(UUID.randomUUID(), org.org(), Instant.now());
            commit(sentinel);

            assertThat(mapper.readTree(client.nextData(2000)).get("eventId").asString()).isEqualTo(sentinel.eventId().toString());
            assertThat(client.nextData(300)).isNull();
        }
    }

    @Test
    void aBurstArrivesInCommitOrderWithNoneLost() throws Exception {
        TestOrg org = signUpOrg();
        UUID incident = UUID.randomUUID();
        VIEWABLE.add(incident);
        try (SseTestClient client = open("incident:" + incident, sessionOf(org))) {
            java.util.List<String> sent = new java.util.ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                InIncident e = incidentEvent(org, incident);
                sent.add(e.eventId().toString());
                commit(e);
            }

            java.util.List<String> received = new java.util.ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                String data = client.nextData(5000);
                assertThat(data).as("event " + i).isNotNull();
                received.add(mapper.readTree(data).get("eventId").asString());
            }
            assertThat(received).isEqualTo(sent);
        }
    }

    @Test
    void aSilentStreamSendsHeartbeats() throws Exception {
        TestOrg org = signUpOrg();
        try (SseTestClient client = open(null, sessionOf(org))) {
            assertThat(client.awaitLine(":heartbeat", 2000)).isEqualTo(":heartbeat");
        }
    }

    @Test
    void aDeactivatedUsersStreamIsClosed() throws Exception {
        TestOrg org = signUpOrg();
        String session = sessionOf(org);
        try (SseTestClient client = open(null, session)) {
            jdbc.sql("update app_user set status = 'DEACTIVATED' where id = ?").param(org.admin().value()).update();

            assertThat(client.awaitLine("nothing-matches-this", 3000)).isEqualTo(SseTestClient.END);
        }
    }
}
