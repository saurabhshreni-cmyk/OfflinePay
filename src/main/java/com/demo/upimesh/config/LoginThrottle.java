package com.demo.upimesh.config;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory brute-force limiter: too many failed credentials from one address lock it out for a while. */
public class LoginThrottle {
    static final int MAX_FAILURES = 5;
    static final long LOCK_MILLIS = 15 * 60_000L;
    private static final int MAX_TRACKED = 10_000;

    private record Entry(int failures, long lockedUntil, long lastFailure) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle(Clock clock) { this.clock = clock; }

    /** Seconds the client must wait, or 0 when it may try. */
    public long retryAfterSeconds(String client) {
        Entry e = entries.get(client);
        long now = clock.millis();
        return e == null || e.lockedUntil() <= now ? 0 : Math.max(1, (e.lockedUntil() - now + 999) / 1000);
    }

    public void recordFailure(String client) {
        long now = clock.millis();
        if (entries.size() > MAX_TRACKED) {
            entries.values().removeIf(e -> e.lockedUntil() < now && now - e.lastFailure() > LOCK_MILLIS);
        }
        entries.compute(client, (key, e) -> {
            int failures = e == null || now - e.lastFailure() > LOCK_MILLIS ? 1 : e.failures() + 1;
            boolean lock = failures >= MAX_FAILURES;
            return new Entry(lock ? 0 : failures, lock ? now + LOCK_MILLIS : 0, now);
        });
    }

    public void recordSuccess(String client) { entries.remove(client); }
}
