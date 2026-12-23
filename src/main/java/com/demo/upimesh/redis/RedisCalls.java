package com.demo.upimesh.redis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Runs a Redis call, or the fallback when Redis does not answer. Until Redis has answered, and again
 * after a failure, only one request at a time tries it (at most every two seconds) and all others use
 * the fallback at once. So a dead server costs one short timeout and not one per request.
 */
@Component
@Profile("kafka")
public class RedisCalls {
    private static final Logger log = LoggerFactory.getLogger(RedisCalls.class);
    private static final long PAUSE_NANOS = 2_000_000_000L;

    private final AtomicBoolean trying = new AtomicBoolean();
    private volatile boolean answering;
    private volatile long nextTry = System.nanoTime();

    <T> T orElse(Supplier<T> call, Supplier<T> fallback) {
        if (answering) return attempt(call, fallback);
        if (System.nanoTime() - nextTry < 0 || !trying.compareAndSet(false, true)) return fallback.get();
        try {
            return attempt(call, fallback);
        } finally {
            trying.set(false);
        }
    }

    boolean isAnswering() { return answering; }

    private <T> T attempt(Supplier<T> call, Supplier<T> fallback) {
        try {
            T answer = call.get();
            if (!answering) log.info("Redis answers");
            answering = true;
            return answer;
        } catch (DataAccessException down) {
            log.warn("Redis does not answer, continuing without it: {}", down.getMessage());
            nextTry = System.nanoTime() + PAUSE_NANOS;
            answering = false;
            return fallback.get();
        }
    }
}
