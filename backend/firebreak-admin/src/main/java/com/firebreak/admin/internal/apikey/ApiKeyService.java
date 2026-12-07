package com.firebreak.admin.internal.apikey;

import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.ApiKeyCreated;
import com.firebreak.admin.api.events.ApiKeyRevoked;
import com.firebreak.admin.internal.auth.Tokens;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates, lists and revokes API keys (FR-ADM-05). The raw key is returned once, by {@link #create}; after that only
 * a hash exists. A key never counts as a seat, whatever its role (A3), so nothing here touches seats.
 */
@Service
public class ApiKeyService {

    public static final int MAX_NAME_LENGTH = 100;
    static final String KEY_PREFIX = "fbk_";
    static final int PREFIX_LENGTH = 8;

    public record CreatedKey(ApiKeyRecord key, String rawKey) {}

    private static final String PREFIX_CHARS = "abcdefghjkmnpqrstuvwxyz23456789";
    private final SecureRandom random = new SecureRandom();

    private final ApiKeyRepository keys;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    ApiKeyService(ApiKeyRepository keys, TransactionOperations tx, ApplicationEventPublisher events, Clock clock,
            JsonMapper json) {
        this.keys = keys;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    /** Hash stored for a key: SHA-256 over prefix and secret (the secret is 256 random bits, so no slow hash is needed). */
    static String hashOf(String prefix, String secret) {
        return Tokens.hash(prefix + ":" + secret);
    }

    public CreatedKey create(OrgId org, Actor actor, String rawName, OrgRole role, Instant expiresAt) {
        String name = rawName == null ? "" : Normalizer.normalize(rawName, Normalizer.Form.NFC).strip();
        List<String> problems = new java.util.ArrayList<>();
        if (name.isEmpty()) {
            problems.add("name must not be blank");
        } else if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            problems.add("name must be at most " + MAX_NAME_LENGTH + " characters");
        }
        if (role == null) {
            problems.add("role is required");
        }
        Instant now = Instant.now(clock);
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            problems.add("expiresAt must be in the future");
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Invalid API key", problems);
        }
        return tx.execute(status -> {
            String prefix = newPrefix();
            String secret = Tokens.random();
            ApiKeyRecord key = new ApiKeyRecord(new ApiKeyId(UUID.randomUUID()), org, name, prefix, role, actorName(actor),
                    now, null, expiresAt, null);
            try {
                keys.insert(key, hashOf(prefix, secret));
            } catch (DuplicateKeyException e) {
                throw new IllegalStateException("API key prefix collision; retry", e);
            }
            events.publishEvent(new ApiKeyCreated(UUID.randomUUID(), org, now, key.id(), name, role));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org, actor, "ApiKey", key.id().value().toString(),
                    AuditEvent.Action.CREATED, null, snapshot(key), now));
            return new CreatedKey(key, KEY_PREFIX + prefix + "_" + secret);
        });
    }

    /** Never includes secrets. Revoked keys are listed too (with {@code revokedAt}) so history stays visible. */
    public List<ApiKeyRecord> list(OrgId org) {
        return keys.list(org);
    }

    public ApiKeyRecord get(OrgId org, ApiKeyId id) {
        return keys.find(org, id).orElseThrow(() -> new NotFoundException("API key not found"));
    }

    /** Soft revoke. Revoking a revoked key changes nothing and publishes nothing. */
    public ApiKeyRecord revoke(OrgId org, Actor actor, ApiKeyId id) {
        return tx.execute(status -> {
            ApiKeyRecord before = get(org, id);
            Instant now = Instant.now(clock);
            if (!keys.revoke(id, now)) {
                return before;
            }
            ApiKeyRecord after = get(org, id);
            events.publishEvent(new ApiKeyRevoked(UUID.randomUUID(), org, now, id, before.name(), before.role()));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org, actor, "ApiKey", id.value().toString(),
                    AuditEvent.Action.UPDATED, snapshot(before), snapshot(after), now));
            return after;
        });
    }

    private String newPrefix() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < PREFIX_LENGTH; i++) {
                sb.append(PREFIX_CHARS.charAt(random.nextInt(PREFIX_CHARS.length())));
            }
            if (!keys.prefixExists(sb.toString())) {
                return sb.toString();
            }
        }
        throw new IllegalStateException("Could not find a free API key prefix");
    }

    private static String actorName(Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> u.userId().value().toString();
            case Actor.IntegrationActor i -> i.source();
            case Actor.SystemActor s -> "system:" + s.component();
        };
    }

    private String snapshot(ApiKeyRecord k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", k.name());
        m.put("prefix", k.prefix());
        m.put("role", k.role().name());
        m.put("expiresAt", k.expiresAt() == null ? null : k.expiresAt().toString());
        m.put("revoked", k.revokedAt() != null);
        return json.writeValueAsString(m);
    }
}
