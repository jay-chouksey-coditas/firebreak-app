package com.firebreak.timeline.internal.record;

import com.firebreak.timeline.api.TimelineEntryType;
import java.util.LinkedHashMap;
import java.util.Map;

/** What a mapper makes of an event: the type, a one-line title, an optional body and the structured payload (specs 3.3). */
public record MappedEntry(TimelineEntryType type, String title, String body, Map<String, Object> payload) {

    public MappedEntry {
        payload = payload == null ? new LinkedHashMap<>() : payload;
    }

    public static MappedEntry of(TimelineEntryType type, String title, Map<String, Object> payload) {
        return new MappedEntry(type, title, null, payload);
    }

    /** Payload builder that leaves out null values, so absent fields are absent rather than null. */
    public static final class Payload {

        private final Map<String, Object> map = new LinkedHashMap<>();

        public Payload put(String key, Object value) {
            if (value != null) {
                map.put(key, value instanceof Enum<?> e ? e.name() : value instanceof java.time.Instant i ? i.toString() : value);
            }
            return this;
        }

        public Map<String, Object> build() {
            return map;
        }
    }

    public static Payload fields() {
        return new Payload();
    }
}
