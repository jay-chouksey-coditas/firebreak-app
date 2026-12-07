package com.firebreak.app.config;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * Typed ids travel as a plain canonical UUID string (36 chars, hyphenated). Anything else is rejected:
 * objects, numbers, null, blank or padded strings, and short forms such as "1-1-1-1-1".
 */
final class IdJson {

    private static final Pattern CANONICAL = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private IdJson() {}

    static UUID parse(String text) {
        if (text == null || !CANONICAL.matcher(text).matches()) {
            return null;
        }
        return UUID.fromString(text);
    }

    static <T> void register(SimpleModule module, Class<T> type, Function<UUID, T> factory, Function<T, UUID> accessor) {
        module.addSerializer(type, new ValueSerializer<T>() {
            @Override
            public void serialize(T value, JsonGenerator gen, SerializationContext ctxt) {
                gen.writeString(accessor.apply(value).toString());
            }
        });
        module.addKeySerializer(type, new ValueSerializer<T>() {
            @Override
            public void serialize(T value, JsonGenerator gen, SerializationContext ctxt) {
                gen.writeName(accessor.apply(value).toString());
            }
        });
        module.addDeserializer(type, new ValueDeserializer<T>() {
            @Override
            public T deserialize(JsonParser p, DeserializationContext ctxt) {
                if (!p.hasToken(JsonToken.VALUE_STRING)) {
                    return ctxt.reportInputMismatch(type, "%s must be a UUID string", type.getSimpleName());
                }
                UUID uuid = parse(p.getString());
                if (uuid == null) {
                    return ctxt.reportInputMismatch(type, "%s must be a canonical UUID string", type.getSimpleName());
                }
                return factory.apply(uuid);
            }

            @Override
            public T getNullValue(DeserializationContext ctxt) {
                return ctxt.reportInputMismatch(type, "%s must not be null", type.getSimpleName());
            }
        });
        module.addKeyDeserializer(type, new KeyDeserializer() {
            @Override
            public Object deserializeKey(String key, DeserializationContext ctxt) {
                UUID uuid = parse(key);
                if (uuid == null) {
                    return ctxt.reportInputMismatch(type, "%s key must be a canonical UUID string", type.getSimpleName());
                }
                return factory.apply(uuid);
            }
        });
    }

    static void registerAll(SimpleModule m) {
        register(m, OrgId.class, OrgId::new, OrgId::value);
        register(m, UserId.class, UserId::new, UserId::value);
        register(m, TeamId.class, TeamId::new, TeamId::value);
        register(m, ServiceId.class, ServiceId::new, ServiceId::value);
        register(m, IncidentId.class, IncidentId::new, IncidentId::value);
    }
}
