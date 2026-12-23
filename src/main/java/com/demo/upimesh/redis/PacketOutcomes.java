package com.demo.upimesh.redis;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/** The last outcome of a packet, only for showing it. No payment decision reads this. */
@Service
@Profile("kafka")
public class PacketOutcomes {
    static final String PREFIX = "offlinepay:outcome:";
    static final Duration KEEP = Duration.ofHours(24);
    private static final Pattern PACKET_HASH = Pattern.compile("[0-9a-f]{64}");

    private final StringRedisTemplate redis;
    private final RedisCalls calls;

    public PacketOutcomes(StringRedisTemplate redis, RedisCalls calls) {
        this.redis = redis;
        this.calls = calls;
    }

    public static boolean isPacketHash(Object key) {
        return key instanceof String text && PACKET_HASH.matcher(text).matches();
    }

    /** Ignores a key that is not a packet hash, which only a foreign message can have. */
    public void save(Object packetHash, String outcome) {
        if (!isPacketHash(packetHash)) return;
        calls.orElse(() -> { redis.opsForValue().set(PREFIX + packetHash, outcome, KEEP); return null; }, () -> null);
    }

    public Optional<String> find(String packetHash) {
        return Optional.ofNullable(calls.orElse(() -> redis.opsForValue().get(PREFIX + packetHash), () -> null));
    }
}
