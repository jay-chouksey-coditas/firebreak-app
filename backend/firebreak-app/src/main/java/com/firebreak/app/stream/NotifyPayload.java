package com.firebreak.app.stream;

import com.firebreak.common.OrgId;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The text a node puts in a PostgreSQL {@code NOTIFY}: compact JSON with ids and a reference, never the event body
 * (NOTIFY allows less than 8,000 bytes; this class refuses anything of 7,900 bytes or more rather than truncate).
 * <pre>{"n":nodeId,"e":eventId,"t":"incident:&lt;uuid&gt;","o":orgId,"k":eventType,"i":incidentId?,"r":payloadRef?}</pre>
 */
final class NotifyPayload {

    static final int MAX_BYTES = 7_900;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    record Decoded(String nodeId, PushMessage message) {}

    private NotifyPayload() {}

    /** @throws IllegalArgumentException if the encoded payload would be {@value #MAX_BYTES} bytes or more */
    static String encode(PushMessage m, String nodeId) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("n", nodeId);
        json.put("e", m.eventId().toString());
        json.put("t", m.topic().wire());
        json.put("o", m.orgId().value().toString());
        json.put("k", m.eventType());
        if (m.incidentId() != null) {
            json.put("i", m.incidentId().toString());
        }
        if (m.payloadRef() != null) {
            json.put("r", m.payloadRef());
        }
        String text = MAPPER.writeValueAsString(json);
        int size = text.getBytes(StandardCharsets.UTF_8).length;
        if (size >= MAX_BYTES) {
            throw new IllegalArgumentException("Push payload of " + size + " bytes exceeds the NOTIFY limit; send a reference, not content");
        }
        return text;
    }

    /** @throws IllegalArgumentException for anything that is not a payload written by {@link #encode} */
    static Decoded decode(String text) {
        try {
            JsonNode n = MAPPER.readTree(text);
            return new Decoded(n.get("n").asString(), new PushMessage(UUID.fromString(n.get("e").asString()),
                    Topic.parse(n.get("t").asString()), new OrgId(UUID.fromString(n.get("o").asString())),
                    n.get("k").asString(), n.has("i") ? UUID.fromString(n.get("i").asString()) : null,
                    n.has("r") ? n.get("r").asString() : null));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unreadable push payload", e);
        }
    }
}
