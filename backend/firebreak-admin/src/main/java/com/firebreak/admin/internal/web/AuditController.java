package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.internal.audit.AuditEntryView;
import com.firebreak.admin.internal.audit.AuditQuery;
import com.firebreak.admin.internal.audit.AuditService;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ValidationException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The audit log, newest first, filtered by what the viewer may see (specs 7). Read-only: there is no write path. */
@RestController
@RequestMapping("/api/v1/audit-events")
class AuditController {

    record EntryDto(UUID id, Dtos.ActorDto actor, String entityType, String entityId, String action, JsonNode before,
            JsonNode after, Instant occurredAt, Instant recordedAt) {}

    record EntriesPage(List<EntryDto> items, String nextCursor) {}

    private final AuditService audit;
    private final JsonMapper json;

    AuditController(AuditService audit, JsonMapper json) {
        this.audit = audit;
        this.json = json;
    }

    @Requires(Capability.VIEW_AUDIT_LOG)
    @GetMapping
    EntriesPage list(Caller caller, @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId, @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String action, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size) {
        AuditEvent.Action a = action == null ? null : Body.parseEnum("action", AuditEvent.Action.class, action);
        var query = new AuditQuery(entityType, entityId, actorId, a, instant("from", from), instant("to", to));
        var page = audit.page(caller.org(), caller.requireUser(), query, cursor, size);
        return new EntriesPage(page.items().stream().map(this::dto).toList(), page.nextCursor());
    }

    private EntryDto dto(AuditEntryView e) {
        return new EntryDto(e.id(), Dtos.ActorDto.of(e.actor()), e.entityType(), e.entityId(), e.action().name(),
                tree(e.before()), tree(e.after()), e.occurredAt(), e.recordedAt());
    }

    private JsonNode tree(String raw) {
        return raw == null ? null : json.readTree(raw);
    }

    private static Instant instant(String name, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            throw new ValidationException("Invalid audit filter", List.of(name + " must be an ISO-8601 instant"));
        }
    }
}
