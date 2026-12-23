package com.demo.upimesh.redis;

import com.demo.upimesh.service.PacketClaims;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Claims that end by themselves, so a crashed worker cannot block a packet for long. When Redis is
 * down every claim succeeds: settlement goes on and the unique packet hash stops a second one.
 */
@Service
@Profile("kafka")
public class RedisPacketClaims implements PacketClaims {
    static final String PREFIX = "offlinepay:claim:";
    /** Compare and delete in one step; between two steps the claim could pass to another worker. */
    private static final RedisScript<Long> DELETE_IF_OWNER = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;
    private final RedisCalls calls;
    private final Duration lease;

    public RedisPacketClaims(StringRedisTemplate redis, RedisCalls calls,
            @Value("${offlinepay.redis.claim-lease}") Duration lease) {
        this.redis = redis;
        this.calls = calls;
        this.lease = lease;
    }

    @Override
    public boolean claim(String packetHash, String owner) {
        return calls.orElse(() -> Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(PREFIX + packetHash, owner, lease)), () -> true);
    }

    @Override
    public void release(String packetHash, String owner) {
        calls.orElse(() -> redis.execute(DELETE_IF_OWNER, List.of(PREFIX + packetHash), owner), () -> 0L);
    }

    @Override
    public int size() { return calls.orElse(() -> keys().size(), () -> 0); }

    @Override
    public void clear() { calls.orElse(() -> redis.delete(keys()), () -> 0L); }

    private Set<String> keys() {
        Set<String> keys = new HashSet<>();
        try (var found = redis.scan(ScanOptions.scanOptions().match(PREFIX + "*").count(500).build())) {
            found.forEachRemaining(keys::add);
        }
        return keys;
    }
}
