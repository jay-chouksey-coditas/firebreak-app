package com.firebreak.timeline.internal.domain;

import com.firebreak.common.Actor;
import com.firebreak.timeline.api.TimelineEntryType;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The stable projection of an entry that goes into AuditEvent before/after JSON (T4, NFR-07).
 *
 * <p>Two deliberate omissions, both about personal data that must be removable (NFR-08, GAP-01, GAP-02):
 * evidence entries never put {@code label} or {@code url} into the audit log, only the evidence id and kind, so a later
 * redaction does not have to rewrite the append-only audit store; and the {@code raw} event JSON of OTHER entries is left
 * out, because it is a copy of another module's event.
 */
public final class EntryJson {

    private EntryJson() {}

    public static Map<String, Object> of(TimelineEntry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id().value().toString());
        m.put("incidentId", e.incidentId().value().toString());
        m.put("sequence", e.sequence());
        m.put("type", e.type().name());
        m.put("origin", e.origin().name());
        m.put("occurredAt", e.occurredAt().toString());
        m.put("recordedAt", e.recordedAt().toString());
        m.put("actor", actor(e.actor()));
        if (e.type() != TimelineEntryType.EVIDENCE) {
            // an evidence title is generated from the label, so it is left out together with it
            m.put("title", e.title());
        }
        m.put("body", e.body());
        m.put("sourceEvent", e.sourceEvent());
        m.put("backdated", e.backdated());
        m.put("retracted", e.retracted());
        if (e.retracted()) {
            m.put("retractedBy", actor(e.retractedBy()));
            m.put("retractedAt", e.retractedAt().toString());
            m.put("retractReason", e.retractReason());
        }
        m.put("version", e.version());
        m.put("payload", payload(e));
        return m;
    }

    /** The audit record of a redaction: who, what (evidence id) and why, never the removed values (T4). */
    public static Map<String, Object> redaction(String evidenceId, boolean redacted, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("evidenceId", evidenceId);
        m.put("redacted", redacted);
        if (reason != null) {
            m.put("reason", reason);
        }
        return m;
    }

    public static String actor(Actor a) {
        if (a == null) {
            return null;
        }
        return switch (a) {
            case Actor.UserActor u -> "USER:" + u.userId().value();
            case Actor.SystemActor s -> "SYSTEM:" + s.component();
            case Actor.IntegrationActor i -> "INTEGRATION:" + i.source();
        };
    }

    private static Map<String, Object> payload(TimelineEntry e) {
        Map<String, Object> p = new LinkedHashMap<>(e.payload());
        if (e.type() == TimelineEntryType.EVIDENCE) {
            p.remove("label");
            p.remove("url");
        }
        if (e.type() == TimelineEntryType.OTHER) {
            p.remove("raw");
        }
        return p;
    }
}
