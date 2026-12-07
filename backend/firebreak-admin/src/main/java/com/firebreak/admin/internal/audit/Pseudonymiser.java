package com.firebreak.admin.internal.audit;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Optional;
import org.springframework.stereotype.Component;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Replaces a user's personal fields in an audit payload with vault tokens (decision B4), and puts the real values
 * back when the entry is shown. Only top-level {@code name}, {@code email} and {@code contactMethods} of a User
 * payload are personal; everything else is stored as is.
 */
@Component
public class Pseudonymiser {

    /** Shown in place of a value whose user has since been anonymised. */
    public static final String REMOVED = "[removed]";

    static final Set<String> PERSONAL_FIELDS = Set.of("name", "email", "contactMethods");

    private final PersonalDataVault vault;
    private final JsonMapper json;

    public Pseudonymiser(PersonalDataVault vault, JsonMapper json) {
        this.vault = vault;
        this.json = json;
    }

    /** @return the payload with personal values replaced by tokens; null stays null */
    public String pseudonymise(OrgId org, UserId user, String payload) {
        if (payload == null) {
            return null;
        }
        ObjectNode obj = parseObject(payload);
        for (String field : PERSONAL_FIELDS) {
            JsonNode value = obj.get(field);
            if (value != null && !value.isNull() && !isToken(value)) {
                obj.put(field, vault.store(org, user, json.writeValueAsString(value)));
            }
        }
        return json.writeValueAsString(obj);
    }

    /** @return the payload with tokens replaced by the real values, or {@link #REMOVED} where they are gone */
    public String restore(OrgId org, String payload) {
        if (payload == null) {
            return null;
        }
        Optional<ObjectNode> parsed = tryParseObject(payload);
        if (parsed.isEmpty()) {
            return payload;
        }
        ObjectNode obj = parsed.get();
        for (String field : PERSONAL_FIELDS) {
            JsonNode value = obj.get(field);
            if (value != null && isToken(value)) {
                Optional<String> real = vault.resolve(org, value.asString());
                if (real.isPresent()) {
                    obj.set(field, json.readTree(real.get()));
                } else {
                    obj.put(field, REMOVED);
                }
            }
        }
        return json.writeValueAsString(obj);
    }

    private static boolean isToken(JsonNode v) {
        return v.isString() && v.asString().startsWith(PersonalDataVault.TOKEN_PREFIX);
    }

    private ObjectNode parseObject(String payload) {
        return tryParseObject(payload).orElseThrow(() ->
                new IllegalArgumentException("a User audit payload must be a JSON object"));
    }

    private Optional<ObjectNode> tryParseObject(String payload) {
        try {
            JsonNode n = json.readTree(payload);
            return n instanceof ObjectNode o ? Optional.of(o) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
