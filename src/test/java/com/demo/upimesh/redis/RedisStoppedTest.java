package com.demo.upimesh.redis;

import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.PacketIntake;
import com.demo.upimesh.service.SimulationJournal;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Redis works, then its container is really stopped while Kafka and the application keep running. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:redisStopped;DB_CLOSE_DELAY=-1",
        "offlinepay.hosted.rate-limit-per-minute=3"})
@ActiveProfiles("kafka")
@Testcontainers(disabledWithoutDocker = true)
class RedisStoppedTest {
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.9.2");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379).withTmpFs(Map.of("/data", "rw"));

    @DynamicPropertySource
    static void servers(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Autowired DemoService demo;
    @Autowired PacketIntake intake;
    @Autowired HybridCryptoService crypto;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    @Autowired SimulationJournal journal;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisCalls calls;
    @Autowired TestRestTemplate http;

    private MeshPacket payment() throws Exception {
        return demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
    }

    private void awaitAttempts(Map<String, Long> expected) {
        Awaitility.await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertEquals(expected, journal.snapshot().get("attempts")));
    }

    @Test void paymentsStillSettleOnceAndTheRateLimitStillWorks() throws Exception {
        assertTrue(calls.isAnswering(), "Redis is connected before the first message arrives");
        MeshPacket first = payment();
        intake.submit(first, "bridge", 1);
        awaitAttempts(Map.of("SETTLED", 1L));
        assertEquals(Boolean.TRUE, redis.hasKey(RedisPacketClaims.PREFIX + crypto.hashCiphertext(first.getCiphertext())));

        REDIS.stop();

        for (int i = 0; i < 5; i++) {
            MeshPacket packet = payment();
            intake.submit(packet, "bridge", 1);
            intake.submit(packet, "other-bridge", 1);
        }
        awaitAttempts(Map.of("SETTLED", 6L, "DUPLICATE_DROPPED", 5L));
        assertEquals(6, transactions.count());
        assertEquals(new BigDecimal("4940.00"), accounts.findById("alice@demo").orElseThrow().getBalance());

        long start = System.nanoTime();
        List<Integer> answers = IntStream.range(0, 8).map(i ->
                http.postForEntity("/api/mesh/gossip", null, String.class).getStatusCode().value()).boxed().toList();
        assertTrue(Set.of(200, 429).containsAll(answers), "no server errors: " + answers);
        long blocked = answers.stream().filter(status -> status == 429).count();
        long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertTrue(blocked >= 2, "blocked: " + blocked);
        assertTrue(millis < 4000, "eight calls took " + millis + " ms");
    }
}
