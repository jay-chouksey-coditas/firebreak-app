package com.firebreak.timeline.api;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One entry of the incident timeline as other modules see it. {@code payload} is the type-specific structured data of
 * specs 3.3 (plain JSON values). retractedBy/editedBy are null until it happens.
 */
public record TimelineEntryView(
        TimelineEntryId id,
        OrgId orgId,
        IncidentId incidentId,
        long sequence,
        TimelineEntryType type,
        Origin origin,
        Instant occurredAt,
        Instant recordedAt,
        Actor actor,
        String title,
        String body,
        Map<String, Object> payload,
        String sourceEvent,
        boolean backdated,
        boolean retracted,
        Actor retractedBy,
        Instant retractedAt,
        String retractReason,
        Instant editedAt,
        Actor editedBy,
        long version,
        List<AnnotationView> annotations) {

    public TimelineEntryView {
        payload = payload == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(payload));
        annotations = annotations == null ? List.of() : List.copyOf(annotations);
    }
}
