package com.firebreak.people.internal;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Builds the one AuditEvent of a successful write (NFR-07) with before and after JSON; ids as plain strings. */
@Component("peopleAuditRecorder")
public class AuditRecorder {

    public static final String ROLE_DEFINITION = "RoleDefinition";
    public static final String ROLE_ASSIGNMENT = "RoleAssignment";
    public static final String PAGE = "Page";
    public static final String SETTINGS = "PeopleSettings";

    private final Clock clock;
    private final JsonMapper json;

    public AuditRecorder(Clock clock, JsonMapper json) {
        this.clock = clock;
        this.json = json;
    }

    public void record(Outbox out, OrgId org, Actor actor, String entityType, Object entityId, AuditEvent.Action action,
            Map<String, Object> before, Map<String, Object> after) {
        out.add(new AuditEvent(UUID.randomUUID(), org, actor, entityType, String.valueOf(entityId), action,
                before == null ? null : json.writeValueAsString(before), after == null ? null : json.writeValueAsString(after),
                clock.instant()));
    }
}
