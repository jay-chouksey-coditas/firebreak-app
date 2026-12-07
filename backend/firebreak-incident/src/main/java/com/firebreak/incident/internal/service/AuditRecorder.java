package com.firebreak.incident.internal.service;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.incident.internal.domain.Incident;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Builds the one {@link AuditEvent} of a successful write (NFR-07), with before and after JSON; ids as plain strings. */
@Component
public class AuditRecorder {

    public static final String INCIDENT = "Incident";
    public static final String SEVERITY = "SeverityDefinition";
    public static final String TYPE = "IncidentType";

    private final Clock clock;
    private final JsonMapper json;

    public AuditRecorder(Clock clock, JsonMapper json) {
        this.clock = clock;
        this.json = json;
    }

    public void record(Outbox out, OrgId org, Actor actor, String entityType, UUID entityId, AuditEvent.Action action,
            Map<String, Object> before, Map<String, Object> after) {
        out.add(new AuditEvent(UUID.randomUUID(), org, actor, entityType, entityId.toString(), action,
                before == null ? null : json.writeValueAsString(before), after == null ? null : json.writeValueAsString(after),
                clock.instant()));
    }

    /** The audited fields of an incident. */
    public static Map<String, Object> of(Incident i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id().value().toString());
        m.put("number", i.number());
        m.put("title", i.title());
        m.put("typeId", i.typeId() == null ? null : i.typeId().value().toString());
        m.put("severityId", i.severityId() == null ? null : i.severityId().value().toString());
        m.put("state", i.state().name());
        m.put("visibility", i.visibility().name());
        m.put("services", i.services().stream().map(s -> s.value().toString()).sorted().toList());
        m.put("falseAlarm", i.falseAlarm());
        m.put("closedWithoutPir", i.closedWithoutPir());
        m.put("reopenCount", i.reopenCount());
        m.put("detectedAt", str(i.detectedAt()));
        m.put("declaredAt", str(i.declaredAt()));
        m.put("mitigatedAt", str(i.mitigatedAt()));
        m.put("resolvedAt", str(i.resolvedAt()));
        m.put("closedAt", str(i.closedAt()));
        m.put("version", i.version());
        return m;
    }

    static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
