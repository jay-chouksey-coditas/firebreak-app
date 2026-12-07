package com.firebreak.admin.internal.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A sliding-window rate limit per key (login: IP plus email; API keys: key prefix). In memory, so it limits per
 * node: enough to stop guessing against one node, with per-credential lockout in the database as the shared
 * backstop (NFR-06).
 */
public final class LoginRateLimiter {

    private final Clock clock;
    private final int maxAttempts;
    private final Duration window;
    private final ConcurrentHashMap<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    public LoginRateLimiter(Clock clock, int maxAttempts, Duration window) {
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.window = window;
    }

    /** Counts this attempt. @return false when the key has used up its attempts in the window */
    public boolean tryAcquire(String key) {
        Instant now = Instant.now(clock);
        Instant cutoff = now.minus(window);
        Deque<Instant> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && !q.peekFirst().isAfter(cutoff)) {
                q.pollFirst();
            }
            if (q.size() >= maxAttempts) {
                return false;
            }
            q.addLast(now);
            return true;
        }
    }

    /** Whether the key is at its limit, without counting an attempt. */
    public boolean isLimited(String key) {
        Deque<Instant> q = hits.get(key);
        if (q == null) {
            return false;
        }
        Instant cutoff = Instant.now(clock).minus(window);
        synchronized (q) {
            while (!q.isEmpty() && !q.peekFirst().isAfter(cutoff)) {
                q.pollFirst();
            }
            return q.size() >= maxAttempts;
        }
    }

    /** Counts an attempt unconditionally (used to count only failures). */
    public void record(String key) {
        tryAcquire(key);
    }

    /** Drops keys with no recent attempts; call now and then to bound memory. */
    public void prune() {
        Instant cutoff = Instant.now(clock).minus(window);
        hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                return e.getValue().isEmpty() || !e.getValue().peekLast().isAfter(cutoff);
            }
        });
    }
}
