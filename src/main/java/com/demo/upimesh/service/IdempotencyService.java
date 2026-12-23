package com.demo.upimesh.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory idempotency cache, used by default. The "kafka" profile uses
 * RedisPacketClaims instead.
 *
 * The contract:
 *   - claim(hash, owner) returns true on first call, false on every call after that
 *     (within the TTL window)
 *   - the operation is atomic — even if 100 threads call claim(hash) at the
 *     same instant, exactly one returns true
 *
 * This is what kills the "three bridges deliver simultaneously" problem.
 * ConcurrentHashMap.putIfAbsent is the JVM-local equivalent of Redis SETNX.
 */
@Service
@Profile("!kafka")
public class IdempotencyService implements PacketClaims {

    private record Claim(String owner, Instant at) {}

    private final Map<String, Claim> seen = new ConcurrentHashMap<>();

    @Value("${upi.mesh.idempotency-ttl-seconds:86400}")
    private long ttlSeconds;

    /**
     * Try to claim a hash. Returns true if this caller is the first; false if
     * someone else already claimed it (i.e. the packet is a duplicate).
     */
    @Override
    public boolean claim(String packetHash, String owner) {
        return seen.putIfAbsent(packetHash, new Claim(owner, Instant.now())) == null;
    }

    /**
     * Give back a claim whose settlement did not commit, so a later redelivery of the same
     * packet is processed rather than dropped as a duplicate. Never call this after a
     * successful settlement.
     */
    @Override
    public void release(String packetHash, String owner) {
        seen.computeIfPresent(packetHash, (hash, claim) -> claim.owner().equals(owner) ? null : claim);
    }

    @Override
    public int size() {
        return seen.size();
    }

    /** Periodically evict entries past their TTL so the map doesn't grow forever. */
    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant cutoff = Instant.now().minusSeconds(ttlSeconds);
        seen.entrySet().removeIf(e -> e.getValue().at().isBefore(cutoff));
    }

    /** Test/demo helper. */
    @Override
    public void clear() {
        seen.clear();
    }
}
