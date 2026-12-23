package com.demo.upimesh.redis;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** No Redis here: a slow, failing call stands in for a server that never answers. */
class RedisCallsTest {
    @Test void onlyOneOfManyRequestsWaitsForADeadServer() throws Exception {
        RedisCalls calls = new RedisCalls();
        AtomicInteger waited = new AtomicInteger();
        List<Future<String>> answers = new ArrayList<>();
        var pool = Executors.newFixedThreadPool(20);
        try {
            for (int i = 0; i < 20; i++) {
                answers.add(pool.submit(() -> calls.orElse(() -> {
                    waited.incrementAndGet();
                    pause(300);
                    throw new QueryTimeoutException("no answer (test)");
                }, () -> "fallback")));
            }
            for (Future<String> answer : answers) assertEquals("fallback", answer.get());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, waited.get());
    }

    private static void pause(long millis) {
        try { Thread.sleep(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
