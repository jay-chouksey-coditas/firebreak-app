package com.firebreak.admin.internal.web;

import com.firebreak.common.ValidationException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Reads JSON request bodies where "field absent" and "field null" mean different things (PATCH), and refuses
 * fields the endpoint does not own (for example {@code workingDays} or {@code plan} on {@code PATCH /org}).
 * Every problem is a 400 with a readable detail.
 */
final class Body {

    private final JsonNode node;

    private Body(JsonNode node) {
        this.node = node;
    }

    static Body of(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw bad("request body must be a JSON object");
        }
        List<String> unknown = new ArrayList<>();
        for (String name : node.propertyNames()) {
            if (!allowed.contains(name)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw new ValidationException("Invalid request", unknown.stream().map(n -> n + " is not a field of this request").toList());
        }
        return new Body(node);
    }

    boolean has(String name) {
        return node.has(name);
    }

    boolean isNull(String name) {
        return node.has(name) && node.get(name).isNull();
    }

    JsonNode node(String name) {
        return node.get(name);
    }

    String string(String name) {
        JsonNode n = node.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isString()) {
            throw bad(name + " must be a string");
        }
        return n.asString();
    }

    Boolean bool(String name) {
        JsonNode n = node.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isBoolean()) {
            throw bad(name + " must be true or false");
        }
        return n.asBoolean();
    }

    Integer integer(String name) {
        JsonNode n = node.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isInt()) {
            throw bad(name + " must be a whole number");
        }
        return n.asInt();
    }

    UUID uuid(String name) {
        String s = string(name);
        return s == null ? null : parseUuid(name, s);
    }

    Instant instant(String name) {
        String s = string(name);
        if (s == null) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            throw bad(name + " must be an ISO-8601 instant");
        }
    }

    <E extends Enum<E>> E enumValue(String name, Class<E> type) {
        String s = string(name);
        return s == null ? null : parseEnum(name, type, s);
    }

    List<UUID> uuids(String name) {
        JsonNode n = node.get(name);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isArray()) {
            throw bad(name + " must be a list of ids");
        }
        List<UUID> out = new ArrayList<>();
        for (JsonNode item : n) {
            if (!item.isString()) {
                throw bad(name + " must be a list of ids");
            }
            out.add(parseUuid(name, item.asString()));
        }
        return out;
    }

    static UUID parseUuid(String field, String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw bad(field + " must be an id");
        }
    }

    static <E extends Enum<E>> E parseEnum(String field, Class<E> type, String s) {
        try {
            return Enum.valueOf(type, s);
        } catch (IllegalArgumentException e) {
            throw bad(field + " must be one of " + List.of(type.getEnumConstants()));
        }
    }

    static ValidationException bad(String detail) {
        return new ValidationException("Invalid request", List.of(detail));
    }
}
