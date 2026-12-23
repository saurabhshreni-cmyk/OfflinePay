package com.demo.upimesh.redis;

import com.demo.upimesh.config.ClientAddress;
import com.demo.upimesh.config.RequestCounter;
import com.demo.upimesh.config.RequestGuardFilter;
import com.demo.upimesh.service.PacketClaims;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Claims and the rate limit against a real Redis. Kafka is not needed here, so it is not started. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:redisTests;DB_CLOSE_DELAY=-1",
        "spring.kafka.bootstrap-servers=127.0.0.1:1",
        "spring.kafka.admin.auto-create=false",
        "spring.kafka.listener.auto-startup=false",
        "offlinepay.redis.claim-lease=1s",
        "offlinepay.hosted.rate-limit-per-minute=3"})
@ActiveProfiles("kafka")
@Testcontainers(disabledWithoutDocker = true)
class RedisClaimAndRateLimitTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379).withTmpFs(Map.of("/data", "rw"));

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    private static final String HASH = "a".repeat(64);

    @Autowired PacketClaims claims;
    @Autowired RequestCounter counter;
    @Autowired StringRedisTemplate redis;
    @Autowired TestRestTemplate http;

    @BeforeEach
    void emptyRedis() {
        // Also waits until calls go to Redis again after the test that freezes it.
        Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().until(() -> {
            redis.getRequiredConnectionFactory().getConnection().serverCommands().flushAll();
            claims.claim("probe", "probe");
            return Boolean.TRUE.equals(redis.delete(RedisPacketClaims.PREFIX + "probe"));
        });
    }

    @Test void onlyOneOfManyWorkersGetsTheClaim() {
        long winners = IntStream.range(0, 50).parallel().filter(i -> claims.claim(HASH, "worker-" + i)).count();
        assertEquals(1, winners);
    }

    @Test void claimEndsByItself() {
        assertTrue(claims.claim(HASH, "crashed"));
        assertFalse(claims.claim(HASH, "next"));
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> claims.claim(HASH, "next"));
    }

    @Test void slowWorkerCannotReleaseTheClaimOfAnotherWorker() {
        claims.claim(HASH, "slow");
        redis.delete(RedisPacketClaims.PREFIX + HASH); // the slow worker's claim has ended
        assertTrue(claims.claim(HASH, "second"));

        claims.release(HASH, "slow");
        assertEquals("second", redis.opsForValue().get(RedisPacketClaims.PREFIX + HASH));

        claims.release(HASH, "second");
        assertTrue(claims.claim(HASH, "third"));
    }

    @Test void counterAlwaysHasAnExpiryTime() {
        assertEquals(1, counter.increment("1.2.3.4", 7));
        assertEquals(2, counter.increment("1.2.3.4", 7));
        assertHasExpiry("1.2.3.4:7");

        // Even a counter that somehow lost its expiry gets one back.
        redis.opsForValue().set(RedisRequestCounter.PREFIX + "1.2.3.4:8", "5");
        assertEquals(6, counter.increment("1.2.3.4", 8));
        assertHasExpiry("1.2.3.4:8");
    }

    private void assertHasExpiry(String key) {
        Long seconds = redis.getExpire(RedisRequestCounter.PREFIX + key, TimeUnit.SECONDS);
        assertTrue(seconds != null && seconds > 0 && seconds <= 120, "expiry in seconds: " + seconds);
    }

    private static int call(RequestGuardFilter filter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/mesh/gossip");
        request.setRemoteAddr("9.9.9.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test void rateLimitBlocksOverTheLimitAndResetsInTheNextMinute() throws Exception {
        Instant start = Instant.parse("2026-01-01T10:00:30Z");
        ClientAddress clients = new ClientAddress("");
        // Two filters stand for two moments: the counts live in Redis, not in the filter.
        var thisMinute = new RequestGuardFilter(3, clients, counter, Clock.fixed(start, ZoneOffset.UTC));
        var nextMinute = new RequestGuardFilter(3, clients, counter,
                Clock.fixed(start.plusSeconds(60), ZoneOffset.UTC));

        assertEquals(List.of(200, 200, 200, 429, 429),
                List.of(call(thisMinute), call(thisMinute), call(thisMinute), call(thisMinute), call(thisMinute)));
        assertEquals(200, call(nextMinute));
    }

    @Test void rateLimitWorksOverHttpAndCountsInRedis() {
        // Eight calls are over the limit of 3 even if the minute changes in between.
        long blocked = IntStream.range(0, 8).filter(i ->
                http.postForEntity("/api/mesh/gossip", null, String.class).getStatusCode().value() == 429).count();
        assertTrue(blocked >= 2, "blocked: " + blocked);
        assertFalse(redis.keys(RedisRequestCounter.PREFIX + "*").isEmpty());
        assertEquals(200, http.getForEntity("/api/accounts", String.class).getStatusCode().value());
    }

    /** A frozen Redis accepts connections but never answers: the case where a missing timeout would hang. */
    @Test void frozenRedisDoesNotHoldUpRequestsAndTheLimitStillWorks() {
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            long start = System.nanoTime();
            assertTrue(claims.claim(HASH, "worker"), "settlement goes on without the claim");
            claims.release(HASH, "worker");
            List<Long> counts = IntStream.range(0, 5).mapToObj(i -> counter.increment("5.5.5.5", 9)).toList();
            long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals(List.of(1L, 2L, 3L, 4L, 5L), counts);
            assertTrue(millis < 2000, "seven calls took " + millis + " ms");
        } finally {
            docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }
}
