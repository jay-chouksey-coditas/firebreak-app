package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OnCallProvider;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.admin.internal.apikey.ApiKeyRecord;
import com.firebreak.admin.internal.user.TeamRecord;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.common.Actor;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Response shapes. Ids are plain UUIDs here so the JSON does not depend on how the app serialises typed ids. */
final class Dtos {

    private Dtos() {}

    record ContactDto(String type, String value, boolean primary) {}

    record UserSummaryDto(UUID id, String name, String email, String orgRole, String status, String source,
            List<UUID> teamIds, UUID primaryTeamId) {

        static UserSummaryDto of(UserSummary u) {
            return new UserSummaryDto(u.id().value(), u.name(), u.email(), u.orgRole().name(), u.status().name(),
                    u.source().name(), u.teamIds().stream().map(t -> t.value()).toList(),
                    u.primaryTeamId() == null ? null : u.primaryTeamId().value());
        }
    }

    record UserDto(UUID id, String name, String email, String orgRole, String status, String source, List<UUID> teamIds,
            UUID primaryTeamId, List<ContactDto> contactMethods, Map<String, String> externalIds, Instant createdAt) {

        static UserDto of(UserRecord u) {
            Map<String, String> ids = new java.util.LinkedHashMap<>();
            u.externalIds().forEach((t, v) -> ids.put(t.name(), v));
            return new UserDto(u.id().value(), u.name(), u.email(), u.role().name(), u.status().name(), u.source().name(),
                    u.teamIds().stream().map(t -> t.value()).toList(),
                    u.primaryTeamId() == null ? null : u.primaryTeamId().value(),
                    u.contactMethods().stream().map(c -> new ContactDto(c.type().name(), c.value(), c.primary())).toList(),
                    ids, u.createdAt());
        }
    }

    record ScheduleDto(String provider, String externalScheduleId) {}

    record TeamDto(UUID id, String name, List<UUID> memberIds, List<UUID> leadIds, List<UUID> escalationContactIds,
            ScheduleDto onCallScheduleRef, boolean archived) {

        static TeamDto of(TeamRecord t) {
            return new TeamDto(t.id().value(), t.name(), ids(t.memberIds()), ids(t.leadIds()), ids(t.escalationContactIds()),
                    t.onCallScheduleRef() == null ? null
                            : new ScheduleDto(t.onCallScheduleRef().provider().name(), t.onCallScheduleRef().externalScheduleId()),
                    t.archived());
        }
    }

    record ApiKeyDto(UUID id, String name, String prefix, String role, String createdBy, Instant createdAt,
            Instant lastUsedAt, Instant expiresAt, Instant revokedAt) {

        static ApiKeyDto of(ApiKeyRecord k) {
            return new ApiKeyDto(k.id().value(), k.name(), k.prefix(), k.role().name(), k.createdBy(), k.createdAt(),
                    k.lastUsedAt(), k.expiresAt(), k.revokedAt());
        }
    }

    record ActorDto(String type, String id) {

        static ActorDto of(Actor a) {
            return switch (a) {
                case Actor.UserActor u -> new ActorDto("USER", u.userId().value().toString());
                case Actor.SystemActor s -> new ActorDto("SYSTEM", s.component());
                case Actor.IntegrationActor i -> new ActorDto("INTEGRATION", i.source());
            };
        }
    }

    static List<UUID> ids(List<UserId> ids) {
        return ids.stream().map(UserId::value).toList();
    }

    // ------------------------------------------------------------------ request parsing

    /** Contact methods from a JSON array of {@code {type, value, primary}}. */
    static List<ContactMethod> contacts(JsonNode array) {
        if (array == null || !array.isArray()) {
            throw Body.bad("contactMethods must be a list");
        }
        List<ContactMethod> out = new ArrayList<>();
        for (JsonNode n : array) {
            Body b = Body.of(n, java.util.Set.of("type", "value", "primary"));
            ContactMethodType type = b.enumValue("type", ContactMethodType.class);
            String value = b.string("value");
            if (type == null || value == null || value.isBlank()) {
                throw Body.bad("each contact method needs a type and a value");
            }
            out.add(new ContactMethod(type, value.strip(), Boolean.TRUE.equals(b.bool("primary"))));
        }
        return out;
    }

    /** External ids from a JSON object {@code {SLACK: "U123"}}. */
    static Map<ExternalIdType, String> externalIds(JsonNode object) {
        if (object == null || !object.isObject()) {
            throw Body.bad("externalIds must be an object");
        }
        Map<ExternalIdType, String> out = new EnumMap<>(ExternalIdType.class);
        for (String key : object.propertyNames()) {
            JsonNode v = object.get(key);
            if (!v.isString()) {
                throw Body.bad("externalIds." + key + " must be a string");
            }
            out.put(Body.parseEnum("externalIds key", ExternalIdType.class, key), v.asString());
        }
        return out;
    }

    static OnCallScheduleRef schedule(JsonNode n) {
        Body b = Body.of(n, java.util.Set.of("provider", "externalScheduleId"));
        OnCallProvider provider = b.enumValue("provider", OnCallProvider.class);
        String id = b.string("externalScheduleId");
        if (provider == null || id == null || id.isBlank()) {
            throw Body.bad("onCallScheduleRef needs a provider and an externalScheduleId");
        }
        return new OnCallScheduleRef(provider, id.strip());
    }
}
