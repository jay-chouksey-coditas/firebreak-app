package com.firebreak.timeline.internal.command;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.timeline.api.events.KeyTimestampsUpdated;
import com.firebreak.timeline.api.events.TimelineEntryAdded;
import com.firebreak.timeline.api.events.TimelineEntryAnnotated;
import com.firebreak.timeline.api.events.TimelineEntryEdited;
import com.firebreak.timeline.api.events.TimelineEntryRetracted;
import com.firebreak.timeline.internal.domain.Annotation;
import com.firebreak.timeline.internal.domain.EntryJson;
import com.firebreak.timeline.internal.domain.TimelineEntry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the timeline events and the one AuditEvent that goes with every change (NFR-07, T4) and adds them to the unit of
 * work's outbox. Event times come from the injected Clock, never the system clock.
 */
@Component
public class TimelineEvents {

    public static final String ENTRY = "TimelineEntry";
    public static final String KEY_TIMESTAMPS = "KeyTimestamps";

    private final Clock clock;
    private final JsonMapper json;

    public TimelineEvents(Clock clock, JsonMapper json) {
        this.clock = clock;
        this.json = json;
    }

    /** A new entry: TimelineEntryAdded and AuditEvent(CREATED, before = null). */
    public void created(Outbox out, TimelineEntry e) {
        out.add(new TimelineEntryAdded(UUID.randomUUID(), e.orgId(), clock.instant(), e.incidentId(), e.actor(), e.id(), e.sequence(), e.type(),
                e.origin(), e.occurredAt(), e.title(), e.backdated()));
        audit(out, e.orgId(), e.actor(), ENTRY, e.id().value(), AuditEvent.Action.CREATED, null, EntryJson.of(e));
    }

    /** A change of title, body, occurredAt or retraction state: TimelineEntryEdited and AuditEvent(UPDATED). */
    public void edited(Outbox out, TimelineEntry after, Actor actor, List<String> changedFields, Map<String, Object> before) {
        out.add(new TimelineEntryEdited(UUID.randomUUID(), after.orgId(), clock.instant(), after.incidentId(), actor, after.id(), after.version(),
                changedFields));
        audit(out, after.orgId(), actor, ENTRY, after.id().value(), AuditEvent.Action.UPDATED, before, EntryJson.of(after));
    }

    /** Same as {@link #edited} with hand-built audit JSON, for redaction where the removed values must stay out. */
    public void editedWithAudit(Outbox out, TimelineEntry after, Actor actor, List<String> changedFields, Map<String, Object> auditBefore,
            Map<String, Object> auditAfter) {
        out.add(new TimelineEntryEdited(UUID.randomUUID(), after.orgId(), clock.instant(), after.incidentId(), actor, after.id(), after.version(),
                changedFields));
        audit(out, after.orgId(), actor, ENTRY, after.id().value(), AuditEvent.Action.UPDATED, auditBefore, auditAfter);
    }

    /** An annotation added (before = null) or edited by its author. */
    public void annotated(Outbox out, TimelineEntry e, Annotation a, Actor actor, String previousText) {
        out.add(new TimelineEntryAnnotated(UUID.randomUUID(), e.orgId(), clock.instant(), e.incidentId(), actor, e.id(), a.id()));
        Map<String, Object> before = previousText == null ? null : annotation(a, previousText);
        audit(out, e.orgId(), actor, ENTRY, e.id().value(), AuditEvent.Action.UPDATED, before, annotation(a, a.text()));
    }

    public void retracted(Outbox out, TimelineEntry after, Actor actor, Map<String, Object> before) {
        out.add(new TimelineEntryRetracted(UUID.randomUUID(), after.orgId(), clock.instant(), after.incidentId(), actor, after.id(),
                after.retractReason()));
        audit(out, after.orgId(), actor, ENTRY, after.id().value(), AuditEvent.Action.UPDATED, before, EntryJson.of(after));
    }

    public void keyTimestampsUpdated(Outbox out, OrgId org, IncidentId incident, Actor actor, Instant detected, Instant declared, Instant acknowledged,
            Instant mitigated, Instant resolved, Duration tta, Duration ttm, Duration ttr, boolean excluded) {
        out.add(new KeyTimestampsUpdated(UUID.randomUUID(), org, clock.instant(), incident, actor, detected, declared, acknowledged, mitigated,
                resolved, tta, ttm, ttr, excluded));
    }

    /** The single AuditEvent of a change; ids and times are written as plain strings. */
    public void audit(Outbox out, OrgId org, Actor actor, String entityType, Object entityId, AuditEvent.Action action, Map<String, Object> before,
            Map<String, Object> after) {
        out.add(new AuditEvent(UUID.randomUUID(), org, actor, entityType, String.valueOf(entityId), action,
                before == null ? null : json.writeValueAsString(before), after == null ? null : json.writeValueAsString(after), clock.instant()));
    }

    private static Map<String, Object> annotation(Annotation a, String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("annotationId", a.id().value().toString());
        m.put("author", a.author().value().toString());
        m.put("text", text);
        return m;
    }
}
