package com.firebreak.timeline.internal.record;

import com.firebreak.common.IncidentEvent;
import com.firebreak.timeline.api.TimelineEntryType;
import com.firebreak.timeline.internal.domain.EntryLimits;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The unknown-event rule (specs 6.2): an IncidentEvent without a mapper is recorded as OTHER with a humanised class name as
 * title and the event as JSON in the payload, so "every event" is never silently broken by a new upstream event. The actor
 * and occurredAt come from the IncidentEvent contract. A huge or unserialisable event still yields an entry, with the raw
 * JSON replaced by a marker.
 */
@Component
public class UnknownEventMapper {

    /** The raw JSON is cut well below the 16 KB payload limit, leaving room for the other payload fields. */
    static final int RAW_MAX_BYTES = 12 * 1024;
    static final int PREVIEW_CHARS = 2_000;

    private final JsonMapper json;

    public UnknownEventMapper(JsonMapper json) {
        this.json = json;
    }

    public MappedEntry map(IncidentEvent event) {
        String simple = event.getClass().getSimpleName();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", simple);
        payload.put("raw", raw(event));
        return MappedEntry.of(TimelineEntryType.OTHER, Humanizer.sentence(simple), payload);
    }

    @SuppressWarnings("unchecked")
    private Object raw(IncidentEvent event) {
        String text;
        try {
            text = json.writeValueAsString(event);
        } catch (RuntimeException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", "The event could not be serialised");
            return error;
        }
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > RAW_MAX_BYTES) {
            Map<String, Object> marker = new LinkedHashMap<>();
            marker.put("truncated", true);
            marker.put("originalBytes", bytes);
            marker.put("preview", text.substring(0, Math.min(PREVIEW_CHARS, text.length())));
            return marker;
        }
        try {
            return json.readValue(text, LinkedHashMap.class);
        } catch (RuntimeException e) {
            return text;
        }
    }

    static int payloadLimit() {
        return EntryLimits.PAYLOAD_MAX_BYTES;
    }
}
