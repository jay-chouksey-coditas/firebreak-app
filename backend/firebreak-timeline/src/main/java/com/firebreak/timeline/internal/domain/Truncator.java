package com.firebreak.timeline.internal.domain;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps generated and incoming text inside the limits instead of failing: an automatic entry or a pinned message must still
 * be stored when its source is too long (a redelivery loop would be worse), so it is cut and marked. Hand-written input is
 * validated, not cut (see {@link TimelineEntry}).
 */
public final class Truncator {

    public static final String ELLIPSIS = "…";
    public static final String BODY_MARKER = " " + ELLIPSIS + " [truncated]";

    private Truncator() {}

    /** Removes NUL characters, which PostgreSQL text cannot hold; null stays null. */
    public static String clean(String text) {
        return text == null ? null : text.indexOf('\u0000') < 0 ? text : text.replace("\u0000", "");
    }

    public static int length(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }

    /** At most {@code max} characters; longer text ends in an ellipsis. */
    public static String cut(String text, int max) {
        if (text == null || length(text) <= max) {
            return text;
        }
        int end = text.offsetByCodePoints(0, max - 1);
        return text.substring(0, end) + ELLIPSIS;
    }

    public static String title(String text) {
        return cut(clean(text), EntryLimits.TITLE_MAX);
    }

    public static String body(String text) {
        String c = clean(text);
        if (c == null || length(c) <= EntryLimits.BODY_MAX) {
            return c;
        }
        int keep = EntryLimits.BODY_MAX - BODY_MARKER.length();
        return c.substring(0, c.offsetByCodePoints(0, keep)) + BODY_MARKER;
    }

    /** At most {@code max} characters, no marker; used for excerpts. */
    public static String excerpt(String text, int max) {
        String c = clean(text);
        if (c == null || length(c) <= max) {
            return c;
        }
        return c.substring(0, c.offsetByCodePoints(0, max));
    }

    /**
     * The payload itself when its JSON fits 16 KB, otherwise a small marker object (the structured data of one entry never
     * needs more, and a stored row must stay bounded).
     */
    public static Map<String, Object> payload(Map<String, Object> payload, JsonMapper json) {
        if (payload == null || payload.isEmpty()) {
            return payload == null ? new LinkedHashMap<>() : payload;
        }
        int size;
        try {
            size = json.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8).length;
        } catch (RuntimeException e) {
            return marker(-1);
        }
        return size <= EntryLimits.PAYLOAD_MAX_BYTES ? payload : marker(size);
    }

    private static Map<String, Object> marker(int originalBytes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("truncated", true);
        if (originalBytes >= 0) {
            m.put("originalBytes", originalBytes);
        }
        return m;
    }
}
