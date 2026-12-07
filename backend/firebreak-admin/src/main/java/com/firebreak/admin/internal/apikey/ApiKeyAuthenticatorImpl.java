package com.firebreak.admin.internal.apikey;

import com.firebreak.admin.api.ApiKeyAuthenticator;
import com.firebreak.admin.api.ApiKeyPrincipal;
import com.firebreak.admin.internal.auth.LoginRateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Turns a raw key into a principal for the app's request context. Looks the key up by its prefix, then compares the
 * hash in constant time. Unknown, malformed, revoked and expired keys all give the same empty answer. After too many
 * failures against one prefix the prefix is blocked for a minute (the answer stays empty: fail closed).
 */
@Service
public class ApiKeyAuthenticatorImpl implements ApiKeyAuthenticator {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthenticatorImpl.class);
    static final int MAX_FAILURES_PER_MINUTE = 20;
    private static final Duration TOUCH_EVERY = Duration.ofMinutes(1);

    private final ApiKeyRepository keys;
    private final Clock clock;
    private final LoginRateLimiter failures;

    @Autowired
    ApiKeyAuthenticatorImpl(ApiKeyRepository keys, Clock clock) {
        this(keys, clock, new LoginRateLimiter(clock, MAX_FAILURES_PER_MINUTE, Duration.ofMinutes(1)));
    }

    ApiKeyAuthenticatorImpl(ApiKeyRepository keys, Clock clock, LoginRateLimiter failures) {
        this.keys = keys;
        this.clock = clock;
        this.failures = failures;
    }

    @Override
    public Optional<ApiKeyPrincipal> authenticate(String rawKey) {
        String prefix = prefixOf(rawKey);
        if (prefix == null) {
            return Optional.empty();
        }
        if (failures.isLimited(prefix)) {
            log.warn("API key prefix {} is blocked after repeated failures", prefix);
            return Optional.empty();
        }
        String secret = rawKey.substring(ApiKeyService.KEY_PREFIX.length() + ApiKeyService.PREFIX_LENGTH + 1);
        Optional<ApiKeyRepository.Stored> stored = keys.findByPrefix(prefix);
        String expected = stored.map(ApiKeyRepository.Stored::secretHash).orElse(ApiKeyService.hashOf(prefix, "no-such-key"));
        boolean hashMatches = MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                ApiKeyService.hashOf(prefix, secret).getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now(clock);
        if (stored.isEmpty() || !hashMatches || !stored.get().key().validAt(now)) {
            if (stored.isEmpty() || !hashMatches) {
                failures.record(prefix);
            }
            return Optional.empty();
        }
        ApiKeyRecord key = stored.get().key();
        if (key.lastUsedAt() == null || key.lastUsedAt().plus(TOUCH_EVERY).isBefore(now)) {
            keys.touch(key.id(), now);
        }
        return Optional.of(new ApiKeyPrincipal(key.orgId(), key.id(), key.role()));
    }

    /** The prefix of a well-formed key, or null. Format: {@code fbk_<8 chars>_<secret>}. */
    static String prefixOf(String raw) {
        int head = ApiKeyService.KEY_PREFIX.length() + ApiKeyService.PREFIX_LENGTH;
        if (raw == null || raw.length() <= head + 1 || !raw.startsWith(ApiKeyService.KEY_PREFIX) || raw.charAt(head) != '_') {
            return null;
        }
        return raw.substring(ApiKeyService.KEY_PREFIX.length(), head);
    }
}
