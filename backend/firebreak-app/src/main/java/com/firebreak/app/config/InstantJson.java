package com.firebreak.app.config;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * Instants are ISO-8601 strings in UTC with a trailing {@code Z}. Offsets on input are normalised;
 * zone-less strings, epoch numbers and other formats are rejected. Nanoseconds are preserved.
 */
final class InstantJson {

    private InstantJson() {}

    static void register(SimpleModule module) {
        module.addSerializer(Instant.class, new ValueSerializer<Instant>() {
            @Override
            public void serialize(Instant value, JsonGenerator gen, SerializationContext ctxt) {
                gen.writeString(DateTimeFormatter.ISO_INSTANT.format(value));
            }
        });
        module.addDeserializer(Instant.class, new ValueDeserializer<Instant>() {
            @Override
            public Instant deserialize(JsonParser p, DeserializationContext ctxt) {
                if (!p.hasToken(JsonToken.VALUE_STRING)) {
                    return ctxt.reportInputMismatch(Instant.class, "timestamp must be an ISO-8601 string");
                }
                try {
                    return OffsetDateTime.parse(p.getString(), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
                } catch (DateTimeParseException e) {
                    return ctxt.reportInputMismatch(Instant.class, "timestamp must be ISO-8601 with a UTC offset");
                }
            }
        });
    }
}
