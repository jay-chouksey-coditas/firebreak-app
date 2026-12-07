package com.firebreak.people.internal.oncall;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.OnCallAnswer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * A read cache, not a schedule (decision D2): the last successful tool answer per target. It serves the display for 60 s and
 * is kept up to 24 h only as the NFR-02 fallback recipient list. Keys include the organisation, so tenants never mix.
 */
@Component
public class OnCallCache {

    public static final Duration DISPLAY_TTL = Duration.ofSeconds(60);
    public static final Duration FALLBACK_RETENTION = Duration.ofHours(24);
    private static final int EVICT_ABOVE = 10_000;

    private record Key(OrgId org, String target) {
    }

    private record Entry(OnCallAnswer answer, Instant storedAt) {
    }

    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    public OnCallCache(Clock clock) {
        this.clock = clock;
    }

    public void put(OrgId org, String target, OnCallAnswer answer) {
        Instant now = clock.instant();
        if (entries.size() > EVICT_ABOVE) {
            entries.values().removeIf(e -> e.storedAt().plus(FALLBACK_RETENTION).isBefore(now));
        }
        entries.put(new Key(org, target), new Entry(answer, now));
    }

    /** The answer stored at most 60 s ago. */
    public Optional<OnCallAnswer> fresh(OrgId org, String target) {
        return within(org, target, DISPLAY_TTL);
    }

    /** The last successful answer stored at most 24 h ago. */
    public Optional<OnCallAnswer> lastKnown(OrgId org, String target) {
        return within(org, target, FALLBACK_RETENTION);
    }

    private Optional<OnCallAnswer> within(OrgId org, String target, Duration max) {
        Entry e = entries.get(new Key(org, target));
        if (e == null || e.storedAt().plus(max).isBefore(clock.instant())) {
            return Optional.empty();
        }
        return Optional.of(e.answer());
    }
}
