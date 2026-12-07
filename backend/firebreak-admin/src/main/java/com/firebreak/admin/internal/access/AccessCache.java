package com.firebreak.admin.internal.access;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.OrgRoleChanged;
import com.firebreak.admin.api.events.UserDeactivated;
import com.firebreak.admin.api.events.UserReactivated;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * In-memory cache of the role of ACTIVE users, per organisation (NFR-03: access is read on every request). Only
 * active roles are cached, so a user who becomes active (accepting an invite) is seen at once. Admin's own role and
 * status events clear the entry; a short time limit bounds staleness on other nodes.
 */
@Component
public class AccessCache {

    private record Entry(OrgRole role, Instant loadedAt) {}

    private final Clock clock;
    private final Duration ttl;
    private final ConcurrentHashMap<OrgId, ConcurrentHashMap<UserId, Entry>> byOrg = new ConcurrentHashMap<>();

    @Autowired
    AccessCache(Clock clock, @Value("${firebreak.admin.access-cache-seconds:5}") long ttlSeconds) {
        this(clock, Duration.ofSeconds(ttlSeconds));
    }

    public AccessCache(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /** The cached active role, or the loader's answer (cached when present). */
    public Optional<OrgRole> activeRole(OrgId org, UserId user, Supplier<Optional<OrgRole>> loader) {
        var users = byOrg.computeIfAbsent(org, o -> new ConcurrentHashMap<>());
        Instant now = Instant.now(clock);
        Entry e = users.get(user);
        if (e != null && e.loadedAt().plus(ttl).isAfter(now)) {
            return Optional.of(e.role());
        }
        Optional<OrgRole> loaded = loader.get();
        if (loaded.isPresent()) {
            users.put(user, new Entry(loaded.get(), now));
        } else {
            users.remove(user);
        }
        return loaded;
    }

    public void invalidate(OrgId org, UserId user) {
        var users = byOrg.get(org);
        if (users != null) {
            users.remove(user);
        }
    }

    public void invalidate(OrgId org) {
        byOrg.remove(org);
    }

    @ApplicationModuleListener
    void on(OrgRoleChanged e) {
        invalidate(e.orgId(), e.userId());
    }

    @ApplicationModuleListener
    void on(UserDeactivated e) {
        invalidate(e.orgId(), e.userId());
    }

    @ApplicationModuleListener
    void on(UserReactivated e) {
        invalidate(e.orgId(), e.userId());
    }
}
