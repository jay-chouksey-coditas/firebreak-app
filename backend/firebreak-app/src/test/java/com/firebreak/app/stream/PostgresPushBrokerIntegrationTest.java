package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.FirebreakApplication;
import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.apikey.ApiKeyService;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two application nodes on one real PostgreSQL (TC-APP-FAN-001, 002, 011, 020; STR-014): an event committed on node A
 * reaches a browser on node B through LISTEN/NOTIFY.
 *
 * <p>Needs a PostgreSQL server, so it runs only when {@code FIREBREAK_TEST_PG_URL} is set (plus optional
 * {@code FIREBREAK_TEST_PG_USER} / {@code FIREBREAK_TEST_PG_PASSWORD}), for example
 * {@code jdbc:postgresql://localhost:5432/firebreak_test}. The database must be empty or migrated by Firebreak.
 * The default build (H2, no Docker) skips it.
 */
@EnabledIfEnvironmentVariable(named = "FIREBREAK_TEST_PG_URL", matches = ".+")
class PostgresPushBrokerIntegrationTest {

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

    static ConfigurableApplicationContext nodeA;
    static ConfigurableApplicationContext nodeB;
    static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static ConfigurableApplicationContext node() {
        String url = System.getenv("FIREBREAK_TEST_PG_URL");
        String user = System.getenv().getOrDefault("FIREBREAK_TEST_PG_USER", "postgres");
        String password = System.getenv().getOrDefault("FIREBREAK_TEST_PG_PASSWORD", "");
        return new SpringApplicationBuilder(FirebreakApplication.class, Visibility.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--spring.main.banner-mode=off", "--firebreak.stream.broker=postgres",
                        "--firebreak.stream.heartbeat=500ms", "--spring.datasource.url=" + url,
                        "--spring.datasource.username=" + user, "--spring.datasource.password=" + password);
    }

    @BeforeAll
    static void start() {
        nodeA = node();
        nodeB = node();
    }

    @AfterAll
    static void stop() {
        if (nodeB != null) {
            nodeB.close();
        }
        if (nodeA != null) {
            nodeA.close();
        }
    }

    private static int port(ConfigurableApplicationContext c) {
        return Integer.parseInt(c.getEnvironment().getProperty("local.server.port"));
    }

    /** An org and an API key for it, created through node A's real sign-up; the key works on every node. */
    private record Tenant(OrgId org, String token) {}

    private static Tenant tenant() throws Exception {
        String email = "pg-" + UUID.randomUUID() + "@example.test";
        String body = MAPPER.writeValueAsString(Map.of("orgName", "Org " + UUID.randomUUID(), "name", "Admin", "email", email,
                "password", "Str0ng-Passw0rd-Example!"));
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port(nodeA) + "/api/v1/orgs"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        JsonNode json = MAPPER.readTree(r.body());
        OrgId org = new OrgId(UUID.fromString(json.get("orgId").asString()));
        String key = nodeA.getBean(ApiKeyService.class).create(org, new Actor.SystemActor("test"), "pg test", OrgRole.RESPONDER, null).rawKey();
        return new Tenant(org, key);
    }

    private static SseTestClient open(ConfigurableApplicationContext node, String topics, Tenant t) throws Exception {
        SseTestClient c = SseTestClient.open(port(node), "/api/v1/stream?topics=" + topics, t.token());
        assertThat(c.status).isEqualTo(200);
        assertThat(c.awaitLine("event:resync", 5000)).isEqualTo("event:resync");
        assertThat(c.nextData(3000)).isEqualTo("{}");
        return c;
    }

    private static void commitOn(ConfigurableApplicationContext node, Object event) {
        node.getBean(TransactionTemplate.class).executeWithoutResult(s -> node.publishEvent(event));
    }

    private static InIncident incidentEvent(Tenant t, UUID incident) {
        return new InIncident(UUID.randomUUID(), t.org(), Instant.now(), new IncidentId(incident), new Actor.SystemActor("test"));
    }

    private static void awaitListening() throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (nodeA.getBean(PostgresPushBroker.class).isListening() && nodeB.getBean(PostgresPushBroker.class).isListening()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("listeners did not connect");
    }

    @Test
    void anEventCommittedOnNodeAReachesABrowserOnNodeBWithinTwoSeconds() throws Exception {
        awaitListening();
        Tenant t = tenant();
        UUID incident = UUID.randomUUID();
        VIEWABLE.add(incident);
        try (SseTestClient onB = open(nodeB, "incident:" + incident, t)) {
            InIncident event = incidentEvent(t, incident);
            long start = System.nanoTime();

            commitOn(nodeA, event);

            String data = onB.nextData(2000);
            assertThat(data).as("delivered through NOTIFY").isNotNull();
            assertThat(MAPPER.readTree(data).get("eventId").asString()).isEqualTo(event.eventId().toString());
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2000);
        }
    }

    @Test
    void theNodeThatPublishesDeliversExactlyOnce() throws Exception {
        awaitListening();
        Tenant t = tenant();
        try (SseTestClient onA = open(nodeA, "org:" + t.org().value(), t)) {
            OrgLevel event = new OrgLevel(UUID.randomUUID(), t.org(), Instant.now());

            commitOn(nodeA, event);

            assertThat(MAPPER.readTree(onA.nextData(2000)).get("eventId").asString()).isEqualTo(event.eventId().toString());
            assertThat(onA.nextData(700)).as("not again via NOTIFY").isNull();
        }
    }

    @Test
    void nodeBAppliesTheAccessFilterToWhatNodeASent() throws Exception {
        awaitListening();
        Tenant t = tenant();
        UUID restricted = UUID.randomUUID();
        UUID standard = UUID.randomUUID();
        VIEWABLE.add(standard);
        try (SseTestClient onB = open(nodeB, "incident:" + restricted + ",incident:" + standard + ",org:" + t.org().value(), t)) {
            commitOn(nodeA, incidentEvent(t, restricted));
            InIncident visible = incidentEvent(t, standard);
            commitOn(nodeA, visible);

            assertThat(MAPPER.readTree(onB.nextData(2000)).get("eventId").asString()).isEqualTo(visible.eventId().toString());
            assertThat(onB.nextData(500)).isNull();
        }
    }

    @Test
    void aRolledBackTransactionSendsNoNotify() throws Exception {
        awaitListening();
        Tenant t = tenant();
        try (SseTestClient onB = open(nodeB, "org:" + t.org().value(), t)) {
            nodeA.getBean(TransactionTemplate.class).executeWithoutResult(s -> {
                nodeA.publishEvent(new OrgLevel(UUID.randomUUID(), t.org(), Instant.now()));
                s.setRollbackOnly();
            });

            assertThat(onB.nextData(800)).isNull();
        }
    }

    @Test
    void aLostListenConnectionReconnectsCountsAndTellsBrowsersToResync() throws Exception {
        awaitListening();
        Tenant t = tenant();
        MeterRegistry meters = nodeB.getBean(MeterRegistry.class);
        double before = meters.counter(PostgresPushBroker.RECONNECT_COUNTER).count();
        try (SseTestClient onB = open(nodeB, "org:" + t.org().value(), t)) {
            nodeA.getBean(JdbcClient.class)
                    .sql("select pg_terminate_backend(pid) from pg_stat_activity where pid <> pg_backend_pid() and query ilike 'listen firebreak_push%'")
                    .query((rs, n) -> n).list();

            assertThat(onB.awaitLine("event:resync", 10_000)).as("resync after the gap").isEqualTo("event:resync");
            assertThat(meters.counter(PostgresPushBroker.RECONNECT_COUNTER).count()).isGreaterThan(before);
            awaitListening();
            OrgLevel event = new OrgLevel(UUID.randomUUID(), t.org(), Instant.now());
            commitOn(nodeA, event);

            String data = onB.nextData(3000);
            while (data != null && data.equals("{}")) {
                data = onB.nextData(3000);
            }
            assertThat(MAPPER.readTree(data).get("eventId").asString()).isEqualTo(event.eventId().toString());
        }
    }
}
