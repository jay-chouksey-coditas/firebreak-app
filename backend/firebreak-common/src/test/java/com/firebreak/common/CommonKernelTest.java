package com.firebreak.common;

import static com.firebreak.common.Fixtures.*;
import static org.assertj.core.api.Assertions.*;

import com.firebreak.common.Actor.*;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class CommonKernelTest {

    // ---- ids ----
    @Test
    void idsAreRecordsOfOneUuidAndImmutable() {
        for (var t : ID_TYPES) {
            assertThat(t.type().isRecord()).isTrue();
            var comps = t.type().getRecordComponents();
            assertThat(comps).hasSize(1);
            assertThat(comps[0].getType()).isEqualTo(UUID.class);
            assertThat(Modifier.isFinal(t.type().getModifiers())).isTrue();
        }
    }

    @Test
    void idsEqualityKeysAndNullRejection() {
        for (var t : ID_TYPES) {
            assertThat(t.factory().apply(UUID_A)).isEqualTo(t.factory().apply(UUID_A))
                    .hasSameHashCodeAs(t.factory().apply(UUID_A));
            assertThat(t.factory().apply(UUID_A)).isNotEqualTo(t.factory().apply(UUID_B));
            assertThat(t.factory().apply(UUID_A).toString()).contains(UUID_A.toString());
            assertThatNullPointerException().isThrownBy(() -> t.factory().apply(null));
            assertThat(t.factory().apply(new UUID(0, 0))).isNotNull();
            assertThat(t.factory().apply(new UUID(-1, -1))).isNotNull();
            assertThat(Set.of(t.factory().apply(UUID_A)).contains(t.factory().apply(UUID_A))).isTrue();
            for (var u : ID_TYPES) {
                if (t != u) {
                    assertThat(t.factory().apply(UUID_A)).isNotEqualTo(u.factory().apply(UUID_A));
                    assertThat(t.type().isAssignableFrom(u.type())).isFalse();
                }
            }
        }
        var mixed = new HashSet<Object>(List.of(new OrgId(UUID_A), new UserId(UUID_A)));
        assertThat(mixed).hasSize(2);
        assertThat(new OrgId(UUID.fromString(UUID_A.toString().toUpperCase())))
                .isEqualTo(new OrgId(UUID_A));
    }

    // ---- actors ----
    @Test
    void actorIsSealedWithThreePermits() {
        assertThat(Actor.class.isSealed()).isTrue();
        assertThat(Actor.class.getPermittedSubclasses())
                .containsExactlyInAnyOrder(UserActor.class, SystemActor.class, IntegrationActor.class);
    }

    @Test
    void actorValidationAndEquality() {
        var user = new UserActor(new UserId(UUID_A));
        assertThat(user.userId()).isEqualTo(new UserId(UUID_A));
        assertThat(user).isNotEqualTo(new UserActor(new UserId(UUID_B)));
        assertThatNullPointerException().isThrownBy(() -> new UserActor(null));
        assertThat(new SystemActor("x")).isEqualTo(new SystemActor("x"));
        assertThat((Object) new SystemActor("slack")).isNotEqualTo(new IntegrationActor("slack"));
        assertThat(new SystemActor("Slack")).isNotEqualTo(new SystemActor("slack"));
        assertThat(new IntegrationActor(" slack ").source()).isEqualTo(" slack ");
        for (String bad : new String[] {"", "   ", "\t"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new SystemActor(bad));
            assertThatIllegalArgumentException().isThrownBy(() -> new IntegrationActor(bad));
        }
        assertThatNullPointerException().isThrownBy(() -> new SystemActor(null));
        assertThatNullPointerException().isThrownBy(() -> new IntegrationActor(null));
        assertThat(UserActor.class.getRecordComponents()).hasSize(1);
    }

    @Test
    void actorSwitchIsExhaustive() {
        for (Actor a : List.<Actor>of(new UserActor(new UserId(UUID_A)), new SystemActor("s"), new IntegrationActor("i"))) {
            String r = switch (a) {
                case UserActor u -> "u";
                case SystemActor s -> "s";
                case IntegrationActor i -> "i";
            };
            assertThat(r).isNotEmpty();
        }
    }

    // ---- events ----
    record TestEvent(UUID eventId, OrgId orgId, Instant occurredAt) implements DomainEvent {
        TestEvent {
            Objects.requireNonNull(eventId);
            Objects.requireNonNull(orgId);
            Objects.requireNonNull(occurredAt);
        }
    }

    record TestIncidentEvent(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)
            implements IncidentEvent {}

    record TestHiddenEvent(UUID eventId, OrgId orgId, Instant occurredAt, IncidentId incidentId, Actor actor)
            implements IncidentEvent {
        @Override
        public boolean timelineVisible() {
            return false;
        }
    }

    @Test
    void domainEventShape() throws Exception {
        assertThat(DomainEvent.class.isInterface()).isTrue();
        assertThat(Arrays.stream(DomainEvent.class.getDeclaredMethods()).map(m -> m.getName()))
                .containsExactlyInAnyOrder("eventId", "orgId", "occurredAt");
        assertThat(IncidentEvent.class.getMethod("timelineVisible").isDefault()).isTrue();
        assertThat(DomainEvent.class.isAssignableFrom(IncidentEvent.class)).isTrue();
    }

    @Test
    void eventsCarryClockTimeAndAreUnique() {
        var e = new TestEvent(UUID.randomUUID(), new OrgId(UUID_A), Instant.now(FIXED_CLOCK));
        assertThat(e.occurredAt()).isEqualTo(Instant.parse("2026-12-03T10:15:30.123456789Z"));
        assertThat(e.occurredAt().getNano()).isEqualTo(123456789);
        assertThat(Instant.now(IST_CLOCK)).isEqualTo(Instant.now(FIXED_CLOCK));
        var ids = new HashSet<UUID>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(new TestEvent(UUID.randomUUID(), new OrgId(UUID_A), Instant.EPOCH).eventId());
        }
        assertThat(ids).hasSize(10_000);
        assertThatNullPointerException().isThrownBy(() -> new TestEvent(null, new OrgId(UUID_A), Instant.EPOCH));
    }

    @Test
    void incidentEventVisibility() {
        var actor = new SystemActor("comms-reminder");
        var visible = new TestIncidentEvent(UUID.randomUUID(), new OrgId(UUID_A), Instant.EPOCH, new IncidentId(UUID_A), actor);
        var hidden = new TestHiddenEvent(UUID.randomUUID(), new OrgId(UUID_A), Instant.EPOCH, new IncidentId(UUID_A), actor);
        assertThat(visible.timelineVisible()).isTrue();
        assertThat(hidden.timelineVisible()).isFalse();
        assertThat(visible.actor()).isEqualTo(actor);
        assertThat(visible.incidentId()).isEqualTo(new IncidentId(UUID_A));
    }

    @Test
    void requestContextIsReadOnly() {
        for (var m : RequestContext.class.getMethods()) {
            assertThat(m.getParameterCount()).isZero();
            assertThat(m.getReturnType()).isNotEqualTo(void.class);
        }
        RequestContext ctx = new RequestContext() {
            public OrgId orgId() { return new OrgId(UUID_A); }
            public Actor actor() { return new UserActor(new UserId(UUID_B)); }
        };
        assertThat(ctx.orgId()).isEqualTo(new OrgId(UUID_A));
    }

    // ---- audit ----
    private static AuditEvent audit(Actor actor, String type, String entityId, AuditEvent.Action a, String b, String af) {
        return new AuditEvent(UUID.randomUUID(), new OrgId(UUID_A), actor, type, entityId, a, b, af, Instant.now(FIXED_CLOCK));
    }

    @Test
    void auditEventShapeAndValidation() {
        assertThat(AuditEvent.class.isRecord()).isTrue();
        assertThat(DomainEvent.class.isAssignableFrom(AuditEvent.class)).isTrue();
        assertThat(IncidentEvent.class.isAssignableFrom(AuditEvent.class)).isFalse();
        assertThat(AuditEvent.Action.values())
                .containsExactly(AuditEvent.Action.CREATED, AuditEvent.Action.UPDATED, AuditEvent.Action.DELETED);

        var upd = audit(new SystemActor("retention-job"), "Incident", "1", AuditEvent.Action.UPDATED, "{\"title\":\"a\"}", "{\"title\":\"b\"}");
        assertThat(upd.before()).isEqualTo("{\"title\":\"a\"}");
        assertThat(audit(new IntegrationActor("scim"), "User", "u", AuditEvent.Action.CREATED, null, "{}").before()).isNull();
        assertThat(audit(new UserActor(new UserId(UUID_B)), "User", "u", AuditEvent.Action.DELETED, "{}", null).after()).isNull();
        assertThat(audit(new SystemActor("s"), "Incident", "1", AuditEvent.Action.UPDATED, "{}", "{}")).isNotNull();

        assertThatNullPointerException().isThrownBy(() -> audit(null, "T", "1", AuditEvent.Action.CREATED, null, null));
        assertThatNullPointerException().isThrownBy(() -> audit(new SystemActor("s"), null, "1", AuditEvent.Action.CREATED, null, null));
        assertThatNullPointerException().isThrownBy(() -> audit(new SystemActor("s"), "T", null, AuditEvent.Action.CREATED, null, null));
        assertThatNullPointerException().isThrownBy(() -> audit(new SystemActor("s"), "T", "1", null, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> audit(new SystemActor("s"), "  ", "1", AuditEvent.Action.CREATED, null, null));
        assertThat(audit(new SystemActor("s"), "Incident", "1", AuditEvent.Action.CREATED, null, null).entityType())
                .isNotEqualTo("incident");
    }

    @Test
    void auditEventKeepsLargeAndUnicodePayloads() {
        String big = "{\"v\":\"" + "x".repeat(1_000_000) + "\"}";
        String uni = "{\"n\":\"名前 😀 \\u0000 \\\" </script>\"}";
        assertThat(audit(new SystemActor("s"), "T", "1", AuditEvent.Action.UPDATED, big, uni).after()).isEqualTo(uni);
    }

    // ---- exceptions & ApiError ----
    @Test
    void exceptionHierarchy() {
        var cause = new RuntimeException("c");
        List<FirebreakException> all = List.of(new NotFoundException("a", cause), new ForbiddenException("a", cause),
                new ConflictException("a", cause), new ValidationException("a", cause), new UnauthorizedException("a", cause));
        for (var e : all) {
            assertThat(e).isInstanceOf(RuntimeException.class);
            assertThat(e.getMessage()).isEqualTo("a");
            assertThat(e.getCause()).isSameAs(cause);
        }
        var types = List.of(NotFoundException.class, ForbiddenException.class, ConflictException.class, ValidationException.class, UnauthorizedException.class);
        for (var a : types) {
            for (var b : types) {
                if (a != b) assertThat(a.isAssignableFrom(b)).isFalse();
            }
        }
        assertThat(new ValidationException("v", List.of("title", "severity")).details()).containsExactly("title", "severity");
    }

    @Test
    void exceptionsCarryStableCodes() {
        assertThat(new NotFoundException("m").code()).isEqualTo("NOT_FOUND");
        assertThat(new ForbiddenException("m").code()).isEqualTo("FORBIDDEN");
        assertThat(new ConflictException("m").code()).isEqualTo("CONFLICT");
        assertThat(new ValidationException("m").code()).isEqualTo("VALIDATION_FAILED");
        assertThat(new UnauthorizedException("m").code()).isEqualTo("UNAUTHORIZED");
        var e = ConflictException.withCode("SEAT_LIMIT_FREE", "Limit");
        assertThat(e.code()).isEqualTo("SEAT_LIMIT_FREE");
        assertThat(e.getMessage()).isEqualTo("Limit");
        assertThat(ForbiddenException.withCode("PLAN_REQUIRED", "x")).isInstanceOf(ForbiddenException.class);
        assertThat(ValidationException.withCode("BAD", "m", List.of("a")).details()).containsExactly("a");
        assertThatIllegalArgumentException().isThrownBy(() -> ConflictException.withCode(" ", "m"));
        assertThatNullPointerException().isThrownBy(() -> ConflictException.withCode(null, "m"));
    }

    @Test
    void apiErrorContract() {
        var src = new ArrayList<>(List.of("a"));
        var err = new ApiError("NOT_FOUND", "Incident not found", src, "4bf9");
        src.add("b");
        assertThat(err.details()).containsExactly("a");
        assertThatThrownBy(() -> err.details().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(Arrays.stream(ApiError.class.getRecordComponents()).map(c -> c.getName()))
                .containsExactly("code", "message", "details", "traceId");
        assertThat(new ApiError("C", "m", null, null).details()).isEmpty();
        assertThat(new ApiError("C", "m", null, null).traceId()).isNull();
        assertThatIllegalArgumentException().isThrownBy(() -> new ApiError(null, "m", null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ApiError("", "m", null, null));
        assertThatNullPointerException().isThrownBy(() -> new ApiError("C", "m", Arrays.asList("a", null), null));
        assertThat(new ApiError("C", "m", List.of(), "t")).isEqualTo(new ApiError("C", "m", List.of(), "t"));
        assertThat(new ApiError("C", "x".repeat(100_000), List.of(), null).message()).hasSize(100_000);
    }
}
