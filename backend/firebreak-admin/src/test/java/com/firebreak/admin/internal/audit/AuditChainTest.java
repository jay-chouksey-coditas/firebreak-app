package com.firebreak.admin.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditChainTest {

    private static final OrgId ORG_A = new OrgId(UUID.fromString("3f2a1c4e-8b7d-4e21-9a6f-0c5d2e7b9a10"));
    private static final OrgId ORG_B = new OrgId(UUID.fromString("7c1d9e02-5a44-4b3f-8e6a-2d9f0b1c3a55"));
    private static final Instant T0 = Instant.parse("2026-12-03T10:15:30.123456Z");

    private static List<AuditEntry> chain(OrgId org, int n) {
        List<AuditEntry> out = new ArrayList<>();
        String prev = AuditChain.GENESIS;
        for (int i = 0; i < n; i++) {
            UUID eventId = UUID.nameUUIDFromBytes(("e" + i).getBytes());
            var f = new AuditChain.Fields(org, eventId, new Actor.SystemActor("test"), "Incident", "inc-" + i,
                    AuditEvent.Action.UPDATED, "{\"title\":\"a" + i + "\"}", "{\"title\":\"b" + i + "\"}",
                    T0.plusSeconds(i), T0.plusSeconds(i));
            String hash = AuditChain.hash(prev, f);
            out.add(new AuditEntry(UUID.randomUUID(), org, i, eventId, f.actor(), f.entityType(), f.entityId(),
                    f.action(), f.before(), f.after(), f.occurredAt(), f.recordedAt(), prev, hash));
            prev = hash;
        }
        return out;
    }

    @Test
    void chainVerifiesForOneHundredEntries() {
        assertThat(AuditChain.verify(chain(ORG_A, 100)).valid()).isTrue();
    }

    @Test
    void emptyChainIsValid() {
        assertThat(AuditChain.verify(List.of()).valid()).isTrue();
    }

    @Test
    void alteredBeforeJsonFailsVerifyAtThatEntry() {
        List<AuditEntry> entries = new ArrayList<>(chain(ORG_A, 20));
        AuditEntry e = entries.get(7);
        entries.set(7, new AuditEntry(e.id(), e.orgId(), e.seq(), e.eventId(), e.actor(), e.entityType(), e.entityId(),
                e.action(), "{\"title\":\"tampered\"}", e.after(), e.occurredAt(), e.recordedAt(), e.prevHash(), e.hash()));
        var result = AuditChain.verify(entries);
        assertThat(result.valid()).isFalse();
        assertThat(result.firstInvalidSeq()).isEqualTo(7);
    }

    @Test
    void removingAnEntryFromTheMiddleIsDetected() {
        List<AuditEntry> entries = new ArrayList<>(chain(ORG_A, 10));
        entries.remove(4);
        var result = AuditChain.verify(entries);
        assertThat(result.valid()).isFalse();
        assertThat(result.firstInvalidSeq()).isEqualTo(5);
    }

    @Test
    void reorderingIsDetected() {
        List<AuditEntry> entries = new ArrayList<>(chain(ORG_A, 10));
        AuditEntry a = entries.get(3);
        entries.set(3, entries.get(4));
        entries.set(4, a);
        assertThat(AuditChain.verify(entries).valid()).isFalse();
    }

    @Test
    void chainsArePerOrganisation() {
        var a = chain(ORG_A, 5);
        var b = chain(ORG_B, 5);
        assertThat(AuditChain.verify(a).valid()).isTrue();
        assertThat(AuditChain.verify(b).valid()).isTrue();
        // identical content in another org hashes differently
        assertThat(a.get(0).hash()).isNotEqualTo(b.get(0).hash());
    }

    @Test
    void anEntryMovedToAnotherOrgFailsVerification() {
        AuditEntry e = chain(ORG_A, 1).get(0);
        var moved = new AuditEntry(e.id(), ORG_B, e.seq(), e.eventId(), e.actor(), e.entityType(), e.entityId(),
                e.action(), e.before(), e.after(), e.occurredAt(), e.recordedAt(), e.prevHash(), e.hash());
        assertThat(AuditChain.verify(List.of(moved)).valid()).isFalse();
    }

    @Test
    void firstEntryMayFollowARetentionCheckpoint() {
        var entries = chain(ORG_A, 5);
        var tail = entries.subList(2, 5);
        assertThat(AuditChain.verify(tail).valid()).isFalse();
        assertThat(AuditChain.verify(tail, entries.get(1).hash()).valid()).isTrue();
    }

    @Test
    void hashIsDeterministicAndSensitiveToEveryField() {
        var f = new AuditChain.Fields(ORG_A, UUID.randomUUID(), new Actor.UserActor(new UserId(UUID.randomUUID())),
                "T", "1", AuditEvent.Action.CREATED, null, "{}", T0, T0);
        String h = AuditChain.hash("p", f);
        assertThat(AuditChain.hash("p", f)).isEqualTo(h).hasSize(64);
        assertThat(AuditChain.hash("q", f)).isNotEqualTo(h);
        assertThat(AuditChain.hash("p", new AuditChain.Fields(ORG_A, f.eventId(), f.actor(), "T", "2", f.action(),
                null, "{}", T0, T0))).isNotEqualTo(h);
        assertThat(AuditChain.hash("p", new AuditChain.Fields(ORG_A, f.eventId(), f.actor(), "T", "1", f.action(),
                "", "{}", T0, T0))).as("null is not the empty string").isNotEqualTo(h);
        assertThat(AuditChain.hash("p", new AuditChain.Fields(ORG_A, f.eventId(), f.actor(), "T", "1", f.action(),
                null, "{}", T0.plusNanos(5000), T0))).isNotEqualTo(h);
    }

    @Test
    void timestampsAreHashedAtDatabasePrecision() {
        var f1 = new AuditChain.Fields(ORG_A, UUID.randomUUID(), new Actor.SystemActor("s"), "T", "1",
                AuditEvent.Action.CREATED, null, null, Instant.parse("2026-12-03T10:15:30.123456789Z"), T0);
        var f2 = new AuditChain.Fields(ORG_A, f1.eventId(), f1.actor(), "T", "1", AuditEvent.Action.CREATED, null, null,
                Instant.parse("2026-12-03T10:15:30.123456Z"), T0);
        assertThat(AuditChain.hash("p", f1)).isEqualTo(AuditChain.hash("p", f2));
    }
}
