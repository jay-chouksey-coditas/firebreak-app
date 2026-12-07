package com.firebreak.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.*;
import com.firebreak.common.Actor.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The JSON contract of the shared kernel, exercised through the app's real, auto-configured mapper. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CommonJsonContractTest {

    static final UUID A = UUID.fromString("3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10");
    static final UUID B = UUID.fromString("7c1d9e02-5a44-4b3f-8e6a-2d9f0b1c3a55");
    static final String A_STR = "\"" + A + "\"";

    record TestEvent(UUID eventId, OrgId orgId, Instant occurredAt) implements DomainEvent {
        TestEvent {
            java.util.Objects.requireNonNull(eventId);
            java.util.Objects.requireNonNull(orgId);
            java.util.Objects.requireNonNull(occurredAt);
        }
    }

    record TestIncidentEvent(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)
            implements IncidentEvent {}

    record Wrapper(OrgId orgId) {}

    @Autowired JsonMapper mapper;
    @Autowired Clock clock;
    @Autowired List<Clock> clocks;

    static Stream<Class<?>> idTypes() {
        return Stream.of(OrgId.class, UserId.class, TeamId.class, ServiceId.class, IncidentId.class);
    }

    static Object make(Class<?> t, UUID u) {
        return switch (t.getSimpleName()) {
            case "OrgId" -> new OrgId(u);
            case "UserId" -> new UserId(u);
            case "TeamId" -> new TeamId(u);
            case "ServiceId" -> new ServiceId(u);
            default -> new IncidentId(u);
        };
    }

    // ---- ids ----
    @ParameterizedTest
    @MethodSource("idTypes")
    void idIsPlainUuidString(Class<?> t) throws Exception {
        assertThat(mapper.writeValueAsString(make(t, A))).isEqualTo(A_STR);
        assertThat(mapper.readValue(A_STR, t)).isEqualTo(make(t, A));
        assertThat(mapper.readValue(mapper.writeValueAsString(make(t, A)), t)).isEqualTo(make(t, A));
        assertThat(mapper.readValue("\"" + A.toString().toUpperCase() + "\"", t)).isEqualTo(make(t, A));
        assertThat(mapper.writeValueAsString(make(t, new UUID(0, 0)))).contains("00000000-0000-0000-0000-000000000000");
        assertThat(mapper.readValue(mapper.writeValueAsString(make(t, new UUID(-1, -1))), t)).isEqualTo(make(t, new UUID(-1, -1)));
    }

    @ParameterizedTest
    @MethodSource("idTypes")
    void idRejectsAnythingButCanonicalString(Class<?> t) {
        String[] bad = {"\"not-a-uuid\"", "\"123\"", "\"3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a1Z\"", "\"\"", "\"   \"",
            "123", "true", "[]", "[" + A_STR + "]", "{\"value\":" + A_STR + "}", "null",
            "\" " + A + " \"", "\"1-1-1-1-1\"", "\"" + A.toString().replace("-", "") + "\""};
        for (String json : bad) {
            assertThatThrownBy(() -> mapper.readValue(json, t)).as(json).isInstanceOf(tools.jackson.core.JacksonException.class);
        }
    }

    @Test
    void idAsFieldAndNullField() throws Exception {
        assertThat(mapper.writeValueAsString(new Wrapper(new OrgId(A)))).isEqualTo("{\"orgId\":" + A_STR + "}");
        assertThatThrownBy(() -> mapper.readValue("{\"orgId\":null}", Wrapper.class))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
        assertThat(mapper.readValue(A_STR, OrgId.class)).isEqualTo(new OrgId(A));
        // plain strings carry no type: UserId JSON reads as OrgId (documented, SER-034)
        assertThat(mapper.readValue(mapper.writeValueAsString(new UserId(A)), OrgId.class)).isEqualTo(new OrgId(A));
    }

    @Test
    void idAsMapKey() throws Exception {
        var m = Map.of(new OrgId(A), "x");
        String json = mapper.writeValueAsString(m);
        assertThat(json).isEqualTo("{" + A_STR + ":\"x\"}");
        Map<OrgId, String> back = mapper.readValue(json, mapper.getTypeFactory()
                .constructMapType(Map.class, OrgId.class, String.class));
        assertThat(back).isEqualTo(m);
    }

    // ---- events ----
    @Test
    void eventEnvelopeJson() throws Exception {
        Instant t = Instant.parse("2026-12-03T10:15:30.123456789Z");
        var e = new TestEvent(UUID.randomUUID(), new OrgId(A), Instant.now(Clock.fixed(t, ZoneId.of("Asia/Kolkata"))));
        JsonNode n = mapper.readTree(mapper.writeValueAsString(e));
        assertThat(n.propertyNames()).containsExactlyInAnyOrder("eventId", "orgId", "occurredAt");
        assertThat(n.get("orgId").asString()).isEqualTo(A.toString());
        assertThat(n.get("occurredAt").asString()).isEqualTo("2026-12-03T10:15:30.123456789Z");
        assertThat(mapper.readValue(mapper.writeValueAsString(e), TestEvent.class)).isEqualTo(e);
    }

    @Test
    void instantRules() throws Exception {
        String base = "{\"eventId\":\"" + B + "\",\"orgId\":" + A_STR + ",\"occurredAt\":%s}";
        var e = mapper.readValue(base.formatted("\"2026-12-03T15:45:30.123+05:30\""), TestEvent.class);
        assertThat(e.occurredAt()).isEqualTo(Instant.parse("2026-12-03T10:15:30.123Z"));
        assertThat(mapper.writeValueAsString(e)).contains("\"2026-12-03T10:15:30.123Z\"");
        for (String bad : new String[] {"\"2026-12-03T10:15:30\"", "1764756930123", "\"03/12/2026\"", "null"}) {
            assertThatThrownBy(() -> mapper.readValue(base.formatted(bad), TestEvent.class)).as(bad)
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
        for (Instant i : new Instant[] {Instant.EPOCH, Instant.parse("9999-12-31T23:59:59.999999999Z"),
            Instant.parse("2026-12-03T10:15:30.123456789Z")}) {
            var ev = new TestEvent(B, new OrgId(A), i);
            assertThat(mapper.readValue(mapper.writeValueAsString(ev), TestEvent.class)).isEqualTo(ev);
        }
    }

    @Test
    void envelopeFieldsAreRequiredAndUnknownFieldsIgnored() throws Exception {
        String full = "{\"eventId\":\"" + B + "\",\"orgId\":" + A_STR + ",\"occurredAt\":\"2026-12-03T10:15:30Z\"";
        assertThat(mapper.readValue(full + ",\"extra\":1}", TestEvent.class).orgId()).isEqualTo(new OrgId(A));
        for (String missing : new String[] {
            "{\"orgId\":" + A_STR + ",\"occurredAt\":\"2026-12-03T10:15:30Z\"}",
            "{\"eventId\":\"" + B + "\",\"occurredAt\":\"2026-12-03T10:15:30Z\"}",
            "{\"eventId\":\"" + B + "\",\"orgId\":" + A_STR + "}"}) {
            assertThatThrownBy(() -> mapper.readValue(missing, TestEvent.class))
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
    }

    @Test
    void incidentEventRoundTripWithEveryActorAndNoTimelineVisibleKey() throws Exception {
        for (Actor actor : List.<Actor>of(new UserActor(new UserId(B)), new SystemActor("scheduler"), new IntegrationActor("slack"))) {
            var e = new TestIncidentEvent(UUID.randomUUID(), new OrgId(A), Instant.parse("2026-12-03T10:15:30Z"), new IncidentId(A), actor);
            String json = mapper.writeValueAsString(e);
            assertThat(mapper.readTree(json).has("timelineVisible")).isFalse();
            assertThat(mapper.readTree(json).get("incidentId").asString()).isEqualTo(A.toString());
            assertThat(mapper.readValue(json, TestIncidentEvent.class)).isEqualTo(e);
        }
    }

    @Test
    void actorDiscriminator() throws Exception {
        for (Actor a : List.<Actor>of(new UserActor(new UserId(A)), new SystemActor("x"), new IntegrationActor("y"))) {
            assertThat(mapper.readValue(mapper.writeValueAsString(a), Actor.class)).isEqualTo(a);
        }
        assertThat(mapper.writeValueAsString(new SystemActor("x"))).contains("\"type\":\"SYSTEM\"");
        assertThatThrownBy(() -> mapper.readValue("{\"type\":\"ROBOT\",\"component\":\"x\"}", Actor.class))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
    }

    @Test
    void auditEventRoundTrip() throws Exception {
        String payload = "{\"n\":9223372036854775807,\"f\":0.1,\"u\":\"名前😀\"}";
        var e = new AuditEvent(UUID.randomUUID(), new OrgId(A), new UserActor(new UserId(B)), "Incident", "42",
                AuditEvent.Action.UPDATED, payload, null, Instant.parse("2026-12-03T10:15:30Z"));
        String json = mapper.writeValueAsString(e);
        assertThat(mapper.readTree(json).get("action").asString()).isEqualTo("UPDATED");
        assertThat(mapper.readValue(json, AuditEvent.class)).isEqualTo(e);
        String big = "{\"v\":\"" + "x".repeat(1_000_000) + "\"}";
        var large = new AuditEvent(UUID.randomUUID(), new OrgId(A), new SystemActor("s"), "T", "1",
                AuditEvent.Action.CREATED, null, big, Instant.EPOCH);
        assertThat(mapper.readValue(mapper.writeValueAsString(large), AuditEvent.class)).isEqualTo(large);
        for (String bad : new String[] {"ARCHIVED", "created", ""}) {
            String j = json.replace("UPDATED", bad);
            assertThatThrownBy(() -> mapper.readValue(j, AuditEvent.class)).as(bad)
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
    }

    @Test
    void apiErrorShape() throws Exception {
        var err = new ApiError("NOT_FOUND", "Incident not found", List.of("incidentId"), "4bf92f3577b34da6");
        JsonNode n = mapper.readTree(mapper.writeValueAsString(err));
        assertThat(n.propertyNames()).containsExactly("code", "message", "details", "traceId");
        assertThat(n.get("details").isArray()).isTrue();
        assertThat(mapper.writeValueAsString(new ApiError("C", "m", List.of(), null))).contains("\"details\":[]");
        String msg = "q\" \n </script> 😀 שלום " + "x".repeat(100_000);
        var long1 = new ApiError("C", msg, List.of(), null);
        assertThat(mapper.readValue(mapper.writeValueAsString(long1), ApiError.class)).isEqualTo(long1);
    }

    /** The frontend type-checks this same file against @firebreak/shared, so both sides stay in step (SER-011). */
    @Test
    void serialisationMatchesTheGoldenFileUsedByTheTypeScriptCheck() throws Exception {
        JsonNode golden = mapper.readTree(java.nio.file.Files.readString(
                java.nio.file.Path.of("..", "..", "frontend", "packages", "shared", "contract", "golden.json")));
        UUID eventId = B;
        Instant at = Instant.parse("2026-12-03T10:15:30.123456789Z");
        assertThat(mapper.readTree(mapper.writeValueAsString(new TestEvent(eventId, new OrgId(A), at))))
                .isEqualTo(golden.get("domainEvent"));
        assertThat(mapper.readTree(mapper.writeValueAsString(
                new TestIncidentEvent(eventId, new OrgId(A), at, new IncidentId(A), new UserActor(new UserId(B))))))
                .isEqualTo(golden.get("incidentEvent"));
        assertThat(mapper.readTree(mapper.writeValueAsString(new AuditEvent(eventId, new OrgId(A),
                new SystemActor("retention-job"), "Incident", "42", AuditEvent.Action.UPDATED,
                "{\"title\":\"a\"}", null, at)))).isEqualTo(golden.get("auditEvent"));
        assertThat(mapper.readTree(mapper.writeValueAsString(
                new ApiError("NOT_FOUND", "Incident not found", List.of("incidentId"), "4bf92f3577b34da6"))))
                .isEqualTo(golden.get("apiError"));
        assertThat(mapper.readTree(mapper.writeValueAsString(new OrgId(A)))).isEqualTo(golden.get("id"));
    }

    // ---- clock ----
    @Test
    void singleUtcClockBean() {
        assertThat(clocks).hasSize(1);
        assertThat(clock.getZone()).isEqualTo(ZoneId.of("Z"));
    }
}
