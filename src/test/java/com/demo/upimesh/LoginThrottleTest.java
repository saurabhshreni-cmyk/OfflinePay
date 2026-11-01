package com.demo.upimesh;

import com.demo.upimesh.config.LoginThrottle;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

/** Lockout arithmetic with a controllable clock: lock, isolation between clients, expiry and reset. */
class LoginThrottleTest {
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-11-01T00:00:00Z");
        void advance(Duration d) { now = now.plus(d); }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MutableClock clock = new MutableClock();
    private final LoginThrottle throttle = new LoginThrottle(clock);

    private void fail(String client, int times) { for (int i = 0; i < times; i++) throttle.recordFailure(client); }

    @Test void fiveFailuresLockOnlyThatClient() {
        fail("203.0.113.10", 4);
        assertEquals(0, throttle.retryAfterSeconds("203.0.113.10"), "four failures do not lock");
        fail("203.0.113.10", 1);
        assertTrue(throttle.retryAfterSeconds("203.0.113.10") > 0);
        assertEquals(0, throttle.retryAfterSeconds("203.0.113.20"), "another address is unaffected");
    }

    @Test void lockoutExpiresAfterFifteenMinutes() {
        fail("a", 5);
        clock.advance(Duration.ofMinutes(14));
        assertTrue(throttle.retryAfterSeconds("a") > 0, "still locked after 14 minutes");
        clock.advance(Duration.ofMinutes(2));
        assertEquals(0, throttle.retryAfterSeconds("a"), "recovered after the lockout period");
        fail("a", 4);
        assertEquals(0, throttle.retryAfterSeconds("a"), "counter restarts after recovery");
    }

    @Test void successClearsTheCounterAndOldFailuresAgeOut() {
        fail("a", 4);
        throttle.recordSuccess("a");
        fail("a", 4);
        assertEquals(0, throttle.retryAfterSeconds("a"));
        fail("b", 4);
        clock.advance(Duration.ofMinutes(16));
        fail("b", 1);
        assertEquals(0, throttle.retryAfterSeconds("b"), "failures older than the window do not accumulate");
    }
}
