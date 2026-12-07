package com.firebreak.admin.internal.audit;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tamper-evident hash chain (NFR-07). Each entry's hash is SHA-256 over the previous hash plus the entry's
 * fields as a JSON array, so changing, removing or reordering any entry breaks every hash after it. Chains are
 * per organisation: the organisation id is part of what is hashed.
 */
public final class AuditChain {

    /** The {@code prevHash} of an organisation's first entry. After a retention purge it is the purge checkpoint. */
    public static final String GENESIS = "GENESIS";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AuditChain() {}

    /** Everything an entry's hash covers. Timestamps are cut to microseconds, the precision databases store. */
    public record Fields(
            OrgId orgId,
            UUID eventId,
            Actor actor,
            String entityType,
            String entityId,
            AuditEvent.Action action,
            String before,
            String after,
            Instant occurredAt,
            Instant recordedAt) {}

    /** Outcome of {@link #verify}. {@code firstInvalidSeq} is null when the chain is valid. */
    public record VerifyResult(boolean valid, Long firstInvalidSeq, String reason) {
        static VerifyResult ok() {
            return new VerifyResult(true, null, null);
        }

        static VerifyResult broken(long seq, String reason) {
            return new VerifyResult(false, seq, reason);
        }
    }

    public static Instant storedPrecision(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public static String hash(String prevHash, Fields f) {
        List<String> parts = new ArrayList<>();
        parts.add(prevHash);
        parts.add(f.orgId().value().toString());
        parts.add(f.eventId().toString());
        parts.add(ActorCodec.type(f.actor()));
        parts.add(ActorCodec.ref(f.actor()));
        parts.add(f.entityType());
        parts.add(f.entityId());
        parts.add(f.action().name());
        parts.add(f.before());
        parts.add(f.after());
        parts.add(storedPrecision(f.occurredAt()).toString());
        parts.add(storedPrecision(f.recordedAt()).toString());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(JSON.writeValueAsString(parts).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Verifies entries of one organisation in chain order, starting from {@link #GENESIS}. */
    public static VerifyResult verify(List<AuditEntry> entries) {
        return verify(entries, GENESIS);
    }

    /** As {@link #verify(List)} but the first entry must follow {@code firstPrevHash} (a retention checkpoint). */
    public static VerifyResult verify(List<AuditEntry> entries, String firstPrevHash) {
        String expectedPrev = firstPrevHash;
        Long previousSeq = null;
        for (AuditEntry e : entries) {
            if (previousSeq != null && e.seq() != previousSeq + 1) {
                return VerifyResult.broken(e.seq(), "gap or reorder in sequence");
            }
            if (!e.prevHash().equals(expectedPrev)) {
                return VerifyResult.broken(e.seq(), "prevHash does not match the previous entry");
            }
            if (!hash(e.prevHash(), e.fields()).equals(e.hash())) {
                return VerifyResult.broken(e.seq(), "hash does not match the entry's content");
            }
            expectedPrev = e.hash();
            previousSeq = e.seq();
        }
        return VerifyResult.ok();
    }
}
