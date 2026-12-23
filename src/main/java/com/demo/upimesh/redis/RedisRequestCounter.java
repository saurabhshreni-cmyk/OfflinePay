package com.demo.upimesh.redis;

import com.demo.upimesh.config.MemoryRequestCounter;
import com.demo.upimesh.config.RequestCounter;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/** Rate-limit counter in Redis, one key per client and minute. Without Redis it counts in memory. */
@Component
@Profile("kafka")
public class RedisRequestCounter implements RequestCounter {
    static final String PREFIX = "offlinepay:rate:";
    private static final String KEEP_SECONDS = "120";
    /** Count and expiry in one step, so a crash in between cannot leave a counter that never ends. */
    private static final RedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisCalls calls;
    private final RequestCounter memory = new MemoryRequestCounter();

    public RedisRequestCounter(StringRedisTemplate redis, RedisCalls calls) {
        this.redis = redis;
        this.calls = calls;
    }

    @Override
    public long increment(String client, long minute) {
        return calls.orElse(() -> redis.execute(COUNT, List.of(PREFIX + client + ":" + minute), KEEP_SECONDS),
                () -> memory.increment(client, minute));
    }
}
