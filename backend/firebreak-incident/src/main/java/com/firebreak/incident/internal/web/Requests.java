package com.firebreak.incident.internal.web;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.incident.api.DeclarationSource;
import com.firebreak.incident.api.DeclineReason;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.Visibility;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Request bodies of the incident endpoints. Ids arrive as UUIDs; unknown properties are ignored by the app JSON settings. */
final class Requests {

    private Requests() {}

    static ValidationException invalid(String detail) {
        return new ValidationException("Invalid request", List.of(detail));
    }

    /** Writes must carry the version the caller saw (a missing one is a 400, a stale one a 409). */
    static long version(Long version) {
        if (version == null) {
            throw invalid("version: is required");
        }
        return version;
    }

    static <T> T id(UUID value, Function<UUID, T> factory) {
        return value == null ? null : factory.apply(value);
    }

    static SeverityId severity(UUID id) {
        return id(id, SeverityId::new);
    }

    static IncidentTypeId type(UUID id) {
        return id(id, IncidentTypeId::new);
    }

    static Set<ServiceId> services(Set<UUID> ids) {
        return ids == null ? null : ids.stream().map(ServiceId::new).collect(java.util.stream.Collectors.toSet());
    }

    record Declare(String title, UUID severityId, UUID typeId, Set<UUID> affectedServiceIds, Set<UUID> serviceIds,
            Visibility visibility, Instant detectedAt, String impactSummary, UUID declaredBy) {
        Set<UUID> services() {
            return affectedServiceIds != null ? affectedServiceIds : serviceIds;
        }

        DeclarationSource source() {
            return DeclarationSource.WEB;
        }

        UserId declarer() {
            return id(declaredBy, UserId::new);
        }
    }

    record Details(String title, UUID typeId, Long version) {
    }

    record Transition(IncidentState to, String reason, Boolean falseAlarm, Long version) {
    }

    record CloseWithoutPir(String note, Long version) {
    }

    record Severity(UUID severityId, String reason, Long version) {
    }

    record AffectedServices(Set<UUID> serviceIds, Long version) {
    }

    record VisibilityChange(Visibility visibility, Long version) {
    }

    record Timestamps(Instant detectedAt, Instant mitigatedAt, Instant resolvedAt, String reason, Long version) {
    }

    record Member(UUID userId) {
    }

    record BreakGlass(String reason) {
    }

    record Report(String title, String text, Set<UUID> serviceIds, Instant detectedAt) {
    }

    record Promote(UUID severityId, String title, UUID typeId, Visibility visibility, Set<UUID> serviceIds) {
    }

    record Merge(UUID targetIncidentId) {
        IncidentId target() {
            return id(targetIncidentId, IncidentId::new);
        }
    }

    record Dismiss(DeclineReason reason, String note) {
    }

    record SeverityBody(String key, String name, Integer rank, String definition, List<String> examples, Boolean pirRequired) {
    }

    record Order(List<UUID> order) {
    }

    record TypeBody(String name, String description, UUID defaultSeverityId, Visibility defaultVisibility) {
    }
}
