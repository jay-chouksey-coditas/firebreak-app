package com.firebreak.admin.internal.plan;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.events.PlanChanged;
import com.firebreak.common.OrgId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Per-organisation cache of the plan (NFR-03: entitlements are read on many requests). {@link PlanChanged} clears the
 * entry on the node that applied the sync; a short time limit bounds staleness on every other node.
 */
@Component
public class EntitlementCache {

    private record Entry(Plan plan, Instant loadedAt) {}

    private final Clock clock;
    private final Duration ttl;
    private final ConcurrentHashMap<OrgId, Entry> byOrg = new ConcurrentHashMap<>();

    @Autowired
    EntitlementCache(Clock clock, @Value("${firebreak.admin.entitlement-cache-seconds:5}") long ttlSeconds) {
        this(clock, Duration.ofSeconds(ttlSeconds));
    }

    public EntitlementCache(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    public Plan plan(OrgId org, Supplier<Plan> loader) {
        Instant now = Instant.now(clock);
        Entry e = byOrg.get(org);
        if (e != null && e.loadedAt().plus(ttl).isAfter(now)) {
            return e.plan();
        }
        Plan loaded = loader.get();
        byOrg.put(org, new Entry(loaded, now));
        return loaded;
    }

    public void invalidate(OrgId org) {
        byOrg.remove(org);
    }

    @ApplicationModuleListener
    void on(PlanChanged e) {
        invalidate(e.orgId());
    }
}
