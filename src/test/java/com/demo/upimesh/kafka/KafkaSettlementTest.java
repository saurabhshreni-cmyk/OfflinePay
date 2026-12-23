package com.demo.upimesh.kafka;

import com.demo.upimesh.crypto.DemoSenderKeys;
import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.crypto.ServerKeyHolder;
import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.PaymentInstruction;
import com.demo.upimesh.model.Transaction;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.MeshSimulatorService;
import com.demo.upimesh.service.PacketClaims;
import com.demo.upimesh.service.PacketIntake;
import com.demo.upimesh.service.SettlementService;
import com.demo.upimesh.service.SimulationJournal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.CommitFailedException;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.utils.Utils;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** The "kafka" profile against a real Kafka and a real Redis. Needs Docker; skipped when Docker is not available. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:kafkaTests;DB_CLOSE_DELAY=-1",
                // Ten times faster than the real 47 s; KafkaRetryDelaysTest checks the real delays.
                "offlinepay.kafka.first-retry-delay-ms=100", "offlinepay.redis.claim-lease=3s"})
@ActiveProfiles("kafka")
@Testcontainers(disabledWithoutDocker = true)
class KafkaSettlementTest {
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.9.2");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379).withTmpFs(Map.of("/data", "rw"));

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    /** How many offset commits to refuse. The commit then never reaches Kafka, as in a crash just before it. */
    private static final AtomicInteger COMMITS_TO_REFUSE = new AtomicInteger();

    @TestConfiguration
    static class RefusableCommits {
        @Bean
        static BeanPostProcessor refuseCommits() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof DefaultKafkaConsumerFactory<?, ?> factory) {
                        factory.addPostProcessor(RefusableCommits::wrap);
                    }
                    return bean;
                }
            };
        }

        @SuppressWarnings("unchecked")
        private static <K, V> Consumer<K, V> wrap(Consumer<K, V> real) {
            return (Consumer<K, V>) Proxy.newProxyInstance(Consumer.class.getClassLoader(),
                    new Class<?>[] {Consumer.class}, (proxy, method, args) -> {
                        if (method.getName().equals("commitSync")
                                && COMMITS_TO_REFUSE.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                            throw new CommitFailedException("refused by the test");
                        }
                        try {
                            return method.invoke(real, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired DemoService demo;
    @Autowired PacketIntake intake;
    @Autowired HybridCryptoService crypto;
    @Autowired MeshSimulatorService mesh;
    @Autowired SimulationJournal journal;
    @Autowired ServerKeyHolder serverKey;
    @Autowired DemoSenderKeys senderKeys;
    @Autowired PacketClaims claims;
    @Autowired StringRedisTemplate redis;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Value("${offlinepay.kafka.topic}") String topic;
    @Value("${offlinepay.kafka.dead-letter-topic}") String deadLetterTopic;
    @Value("${spring.kafka.consumer.group-id}") String group;
    @SpyBean SettlementService settlement;

    private BigDecimal aliceBefore;
    private BigDecimal bobBefore;
    private long rowsBefore;

    @BeforeEach
    void setUp() {
        mesh.restoreDefaults();
        journal.reset();
        aliceBefore = balance("alice@demo");
        bobBefore = balance("bob@demo");
        rowsBefore = transactions.count();
    }

    private BigDecimal balance(String vpa) { return accounts.findById(vpa).orElseThrow().getBalance(); }

    private MeshPacket payment(String amount) throws Exception {
        return demo.createPacket("alice@demo", "bob@demo", new BigDecimal(amount), "1234", 5);
    }

    private void assertMovedOnce(String total, long newRows) {
        assertEquals(aliceBefore.subtract(new BigDecimal(total)), balance("alice@demo"));
        assertEquals(bobBefore.add(new BigDecimal(total)), balance("bob@demo"));
        assertEquals(rowsBefore + newRows, transactions.count());
    }

    private Map<TopicPartition, Long> stored(String topic) {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
            for (int p = 0; p < KafkaConfig.PARTITIONS; p++) latest.put(new TopicPartition(topic, p), OffsetSpec.latest());
            Map<TopicPartition, Long> ends = new HashMap<>();
            admin.listOffsets(latest).all().get().forEach((tp, info) -> ends.put(tp, info.offset()));
            return ends;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private long storedCount() { return storedCount(topic); }

    private long storedCount(String topic) { return stored(topic).values().stream().mapToLong(Long::longValue).sum(); }

    private long committedCount() {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            return admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get().values().stream()
                    .filter(o -> o != null).mapToLong(o -> o.offset()).sum();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** Every stored message has been handled and its offset committed. */
    private void awaitAllDone() {
        Awaitility.await().atMost(WAIT).pollInterval(Duration.ofMillis(200))
                .untilAsserted(() -> assertEquals(storedCount(), committedCount()));
    }

    private List<ConsumerRecord<String, String>> messagesFor(String key) { return messagesFor(topic, key); }

    private List<ConsumerRecord<String, String>> messagesFor(String topic, String key) {
        try (var reader = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringDeserializer(), new StringDeserializer())) {
            Map<TopicPartition, Long> ends = stored(topic);
            reader.assign(ends.keySet());
            reader.seekToBeginning(ends.keySet());
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (ends.entrySet().stream().anyMatch(e -> reader.position(e.getKey()) < e.getValue())) {
                assertTrue(System.nanoTime() < deadline, "timed out reading the topic");
                reader.poll(Duration.ofMillis(200)).forEach(r -> { if (key.equals(r.key())) found.add(r); });
            }
            return found;
        }
    }

    private ConsumerRecord<String, String> onlyDeadLetter(String key) {
        var found = messagesFor(deadLetterTopic, key);
        assertEquals(1, found.size(), "dead letters for this packet");
        return found.get(0);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    private static int partitionOf(String key) {
        return Utils.toPositive(Utils.murmur2(key.getBytes(StandardCharsets.UTF_8))) % KafkaConfig.PARTITIONS;
    }

    private String hash(MeshPacket packet) throws Exception { return crypto.hashCiphertext(packet.getCiphertext()); }

    /** Settling this packet fails while the switch is on. The error text names accounts on purpose. */
    private AtomicInteger failWhile(AtomicBoolean broken, String packetHash) {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(call -> {
            if (packetHash.equals(call.getArgument(1)) && broken.get()) {
                attempts.incrementAndGet();
                throw new DataAccessResourceFailureException("database down for alice@demo to bob@demo (test)");
            }
            return call.callRealMethod();
        }).when(settlement).settle(any(), anyString(), anyString(), anyInt());
        return attempts;
    }

    /** The real broker refuses every write to the dead-letter topic, or accepts them again. */
    private void deadLetterTopicAcceptsWrites(boolean accepts) throws Exception {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            var limit = new AlterConfigOp(new ConfigEntry("max.message.bytes", accepts ? "1048588" : "1"),
                    AlterConfigOp.OpType.SET);
            admin.incrementalAlterConfigs(Map.of(new ConfigResource(ConfigResource.Type.TOPIC, deadLetterTopic),
                    List.of(limit))).all().get();
        }
    }

    private org.springframework.http.ResponseEntity<Map> upload(MeshPacket packet, String bridge) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Bridge-Node-Id", bridge);
        headers.set("X-Hop-Count", "3");
        return http.postForEntity("/api/bridge/ingest", new HttpEntity<>(packet, headers), Map.class);
    }

    @Test void onePaymentIsQueuedThenSettled() throws Exception {
        MeshPacket packet = payment("10.00");

        var response = upload(packet, "bridge-7");

        assertEquals(202, response.getStatusCode().value());
        assertEquals("QUEUED", response.getBody().get("outcome"));
        awaitAllDone();
        assertMovedOnce("10.00", 1);
        Transaction row = transactions.findTop20ByOrderByIdDesc().get(0);
        assertEquals(Transaction.Status.SETTLED, row.getStatus());
        assertEquals("bridge-7", row.getBridgeNodeId());
        assertEquals(3, row.getHopCount());
    }

    @Test void messageUsesTheHashAsKeyAndHidesThePaymentDetails() throws Exception {
        MeshPacket packet = payment("1.00");
        upload(packet, "bridge-7");
        awaitAllDone();

        var messages = messagesFor(crypto.hashCiphertext(packet.getCiphertext()));

        assertEquals(1, messages.size());
        String value = messages.get(0).value();
        QueuedPacket message = json.readValue(value, QueuedPacket.class);
        assertEquals("bridge-7", message.bridgeNodeId());
        assertEquals(3, message.hopCount());
        assertEquals(packet.getCiphertext(), message.ciphertext());
        assertFalse(value.contains("alice@demo") || value.contains("bob@demo"));
        assertEquals(KafkaConfig.PARTITIONS, kafka.partitionsFor(topic).size());
    }

    @Test void flushAnswers202WithQueuedResults() throws Exception {
        mesh.inject("phone-alice", payment("2.00"));
        mesh.gossipOnce();

        var response = http.postForEntity("/api/mesh/flush", null, Map.class);

        assertEquals(202, response.getStatusCode().value());
        assertTrue(response.getBody().get("results").toString().contains("outcome=QUEUED"));
        awaitAllDone();
        assertMovedOnce("2.00", 1);
    }

    @Test void samePacketUploaded100TimesSettlesOnce() throws Exception {
        MeshPacket packet = payment("25.00");
        long storedBefore = storedCount();

        long queued = IntStream.range(0, 100).parallel()
                .mapToObj(i -> intake.submit(packet, "bridge-" + i, 1).outcome())
                .filter("QUEUED"::equals).count();

        assertEquals(100, queued);
        assertEquals(storedBefore + 100, storedCount());
        awaitAllDone();
        assertMovedOnce("25.00", 1);
        assertEquals(Map.of("SETTLED", 1L, "DUPLICATE_DROPPED", 99L), journal.snapshot().get("attempts"));
        assertEquals(1, messagesFor(crypto.hashCiphertext(packet.getCiphertext())).stream()
                .map(ConsumerRecord::partition).distinct().count(), "all copies are in one partition");
    }

    @Test void paymentsQueuedWhileTheConsumerIsStoppedAllSettleAfterItStarts() throws Exception {
        var consumer = listeners.getListenerContainer(SettlementConsumer.LISTENER_ID);
        consumer.stop();
        assertFalse(consumer.isRunning());
        try {
            long storedBefore = storedCount();
            for (int i = 0; i < 10; i++) assertEquals("QUEUED", intake.submit(payment("3.00"), "bridge", 1).outcome());

            assertEquals(storedBefore + 10, storedCount());
            assertEquals(10, storedCount() - committedCount(), "ten messages are waiting");
            assertMovedOnce("0.00", 0);
        } finally {
            consumer.start();
        }
        awaitAllDone();
        assertMovedOnce("30.00", 10);
    }

    @Test void temporaryErrorIsRetriedAndSettlesOnce() throws Exception {
        MeshPacket packet = payment("4.00");
        AtomicBoolean broken = new AtomicBoolean(true);
        AtomicInteger attempts = failWhile(broken, hash(packet));

        intake.submit(packet, "bridge", 1);
        Awaitility.await().atMost(WAIT).pollInterval(Duration.ofMillis(20)).until(() -> attempts.get() >= 3);

        assertEquals(1, storedCount() - committedCount(), "the failed message must stay uncommitted");
        assertMovedOnce("0.00", 0);
        assertEquals(Map.of(), journal.snapshot().get("attempts"), "a failed try is not a result");

        broken.set(false);
        awaitAllDone();
        assertMovedOnce("4.00", 1);
        assertEquals(List.of(), messagesFor(deadLetterTopic, hash(packet)));
    }

    @Test void paymentThatAlwaysFailsIsMovedAsideAndTheNextOneOnItsPartitionSettles() throws Exception {
        MeshPacket stuck = payment("8.00");
        MeshPacket next = payment("9.00");
        while (partitionOf(hash(next)) != partitionOf(hash(stuck))) next = payment("9.00");
        AtomicBoolean broken = new AtomicBoolean(true);
        AtomicInteger attempts = failWhile(broken, hash(stuck));

        intake.submit(stuck, "bridge-7", 1);
        intake.submit(next, "bridge", 1);
        awaitAllDone();

        assertMovedOnce("9.00", 1);
        assertEquals(1 + KafkaConfig.MAX_RETRIES, attempts.get());
        var original = messagesFor(hash(stuck)).get(0);
        var dead = onlyDeadLetter(hash(stuck));
        assertEquals(messagesFor(hash(next)).get(0).partition(), original.partition(), "same partition");
        assertEquals(original.partition(), dead.partition());
        assertEquals(original.value(), dead.value(), "the message is kept unchanged");
        assertEquals("settlement_failed", header(dead, DeadLetterRecoverer.REASON_HEADER));
        assertEquals(topic + "-" + original.partition() + "@" + original.offset(),
                header(dead, DeadLetterRecoverer.ORIGIN_HEADER));
        assertNoReadablePayment(dead);
        assertEquals(Map.of("FAILED", 1L, "SETTLED", 1L), journal.snapshot().get("attempts"));

        // Not lost: when the cause is gone, uploading the same packet again settles it.
        broken.set(false);
        intake.submit(stuck, "bridge-7", 1);
        awaitAllDone();
        assertMovedOnce("17.00", 2);
    }

    private static void assertNoReadablePayment(ConsumerRecord<String, String> dead) {
        StringBuilder all = new StringBuilder(dead.value());
        dead.headers().forEach(h -> all.append(h.key()).append(new String(h.value(), StandardCharsets.UTF_8)));
        assertFalse(all.toString().contains("@demo"), "a dead letter must not name the accounts");
        assertEquals(2, dead.headers().toArray().length, "only the reason and the origin");
    }

    @Test void failedDeadLetterPublishDoesNotCommitTheOffset() throws Exception {
        MeshPacket forged = payment("5.00");
        forged.setSignature("bm90LWEtc2lnbmF0dXJl");
        deadLetterTopicAcceptsWrites(false);
        try {
            intake.submit(forged, "bridge", 1);

            Awaitility.await().during(Duration.ofSeconds(3)).atMost(WAIT)
                    .untilAsserted(() -> assertEquals(1, storedCount() - committedCount(), "must stay uncommitted"));
            assertEquals(List.of(), messagesFor(deadLetterTopic, hash(forged)));
            assertEquals(Map.of(), journal.snapshot().get("attempts"));
        } finally {
            deadLetterTopicAcceptsWrites(true);
        }
        awaitAllDone();
        assertEquals("invalid_signature", header(onlyDeadLetter(hash(forged)), DeadLetterRecoverer.REASON_HEADER));
        assertEquals(Map.of("INVALID", 1L), journal.snapshot().get("attempts"), "recorded once");
    }

    /** The worker crashed after the claim and before the ledger row. Lease and delays are both a tenth of the real ones. */
    @Test void claimOfACrashedWorkerEndsAndThePaymentSettlesBeforeTheDeadLetterTopic() throws Exception {
        MeshPacket packet = payment("7.00");
        assertTrue(claims.claim(hash(packet), "crashed-worker"));

        intake.submit(packet, "bridge", 1);
        awaitAllDone();

        assertMovedOnce("7.00", 1);
        long waited = transactions.findByPacketHash(hash(packet)).orElseThrow().getSettledAt().toEpochMilli()
                - messagesFor(hash(packet)).get(0).timestamp();
        assertTrue(waited > 2000, "it had to wait for the 3 s claim, but waited " + waited + " ms");
        assertEquals(List.of(), messagesFor(deadLetterTopic, hash(packet)));
        assertEquals(Map.of("SETTLED", 1L), journal.snapshot().get("attempts"));
    }

    @Test void databaseCommittedButOffsetNotCommittedIsADuplicateWithOneDebit() throws Exception {
        MeshPacket packet = payment("11.00");
        long committedBefore = committedCount();
        COMMITS_TO_REFUSE.set(1);

        intake.submit(packet, "bridge", 1);
        awaitAllDone();

        assertEquals(0, COMMITS_TO_REFUSE.get(), "one commit was refused");
        assertEquals(committedBefore + 1, committedCount());
        assertMovedOnce("11.00", 1);
        assertEquals(Map.of("SETTLED", 1L, "DUPLICATE_DROPPED", 1L), journal.snapshot().get("attempts"),
                "Kafka delivered the message again after the ledger row was written");
        assertEquals(List.of(), messagesFor(deadLetterTopic, hash(packet)));
    }

    @Test void statusShowsTheLedgerFirstThenTheLastOutcomeInRedis() throws Exception {
        MeshPacket good = payment("1.00");
        MeshPacket forged = payment("1.00");
        forged.setSignature("bm90LWEtc2lnbmF0dXJl");
        assertEquals("PENDING", status(hash(good)));

        intake.submit(good, "bridge", 1);
        intake.submit(forged, "bridge", 1);
        awaitAllDone();

        assertEquals("SETTLED", status(hash(good)));
        assertEquals("INVALID", status(hash(forged)));
        redis.opsForValue().set("offlinepay:outcome:" + hash(good), "FAILED");
        assertEquals("SETTLED", status(hash(good)), "the ledger wins over Redis");
        assertTrue(redis.getExpire("offlinepay:outcome:" + hash(forged)) > 0, "outcomes expire");
        redis.opsForValue().set("offlinepay:outcome:" + "c".repeat(64), "SETTLED");
        assertEquals("PENDING", status("c".repeat(64)), "only the ledger can say SETTLED");
        assertEquals(400, http.getForEntity("/api/bridge/status/nonsense", Map.class).getStatusCode().value());
    }

    private Object status(String packetHash) {
        return http.getForEntity("/api/bridge/status/" + packetHash, Map.class).getBody().get("outcome");
    }

    /** As when another worker holds the claim and has not settled yet: dropping the copy could lose the payment. */
    @Test void claimedPacketWithoutLedgerRowIsNotDropped() throws Exception {
        MeshPacket packet = payment("7.00");
        String hash = crypto.hashCiphertext(packet.getCiphertext());
        assertTrue(claims.claim(hash, "other-worker"));
        intake.submit(packet, "bridge", 1);

        Awaitility.await().during(Duration.ofSeconds(1)).atMost(WAIT)
                .untilAsserted(() -> assertEquals(1, storedCount() - committedCount(), "must stay uncommitted"));
        assertMovedOnce("0.00", 0);

        claims.release(hash, "other-worker");
        awaitAllDone();
        assertMovedOnce("7.00", 1);
    }

    @Test void badAndUnreadableMessagesGoToTheDeadLetterTopicAtOnce() throws Exception {
        MeshPacket forged = payment("5.00");
        forged.setSignature("bm90LWEtc2lnbmF0dXJl");
        intake.submit(forged, "bridge", 1);
        Map<String, String> unreadable = new HashMap<>();
        unreadable.put("k-text", "not json");
        unreadable.put("k-null-json", "null");
        unreadable.put("k-empty", null);
        for (var bad : unreadable.entrySet()) kafka.send(topic, bad.getKey(), bad.getValue()).get();
        kafka.send(topic, "k-no-packet", "{}").get();

        awaitAllDone();

        assertMovedOnce("0.00", 0);
        verify(settlement, never()).settle(any(), any(), any(), anyInt());
        assertEquals("invalid_signature", header(onlyDeadLetter(hash(forged)), DeadLetterRecoverer.REASON_HEADER));
        assertNoReadablePayment(onlyDeadLetter(hash(forged)));
        long waited = onlyDeadLetter(hash(forged)).timestamp() - messagesFor(hash(forged)).get(0).timestamp();
        assertTrue(waited < 2000, "no retries first (they would take 4.7 s), but waited " + waited + " ms");
        for (var bad : unreadable.entrySet()) {
            var dead = onlyDeadLetter(bad.getKey());
            assertEquals("unreadable_message", header(dead, DeadLetterRecoverer.REASON_HEADER));
            assertEquals(bad.getValue(), dead.value());
        }
        assertEquals("invalid_packet", header(onlyDeadLetter("k-no-packet"), DeadLetterRecoverer.REASON_HEADER));
        assertEquals(Map.of("INVALID", 5L), journal.snapshot().get("attempts"));

        intake.submit(payment("6.00"), "bridge", 1);
        awaitAllDone();
        assertMovedOnce("6.00", 1);
    }

    @Test void duplicatesAndInsufficientFundsAreNotDeadLetters() throws Exception {
        long deadBefore = storedCount(deadLetterTopic);
        MeshPacket tooMuch = payment("999999");

        intake.submit(tooMuch, "bridge", 1);
        intake.submit(tooMuch, "bridge", 1);
        awaitAllDone();

        assertMovedOnce("0.00", 1); // one REJECTED row, no money moved
        assertEquals(Map.of("REJECTED", 1L, "DUPLICATE_DROPPED", 1L), journal.snapshot().get("attempts"));
        assertEquals(deadBefore, storedCount(deadLetterTopic));
    }

    @Test void oldCopyOfASettledPacketIsADuplicateNotADeadLetter() throws Exception {
        var instruction = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal("2.00"), "demo-only",
                UUID.randomUUID().toString(), Instant.now().minus(Duration.ofDays(2)).toEpochMilli());
        MeshPacket old = new MeshPacket();
        old.setPacketId(UUID.randomUUID().toString());
        old.setCiphertext(crypto.encrypt(instruction, serverKey.getPublicKey()));
        old.setSignature(senderKeys.sign("alice@demo", old.getCiphertext()));
        settlement.settle(instruction, hash(old), "bridge", 1); // settled in time, two days ago

        intake.submit(old, "bridge", 1);
        awaitAllDone();

        assertMovedOnce("2.00", 1);
        assertEquals(Map.of("DUPLICATE_DROPPED", 1L), journal.snapshot().get("attempts"));
        assertEquals(List.of(), messagesFor(deadLetterTopic, hash(old)));
    }

    /** Spring stops a consumer on a Java Error; the payment must be retried and the consumer must live on. */
    @Test void javaErrorIsRetriedLikeAnyOtherFailure() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(call -> {
            if (attempts.incrementAndGet() <= 2) throw new StackOverflowError("test");
            return call.callRealMethod();
        }).when(settlement).settle(any(), anyString(), anyString(), anyInt());

        intake.submit(payment("3.00"), "bridge", 1);
        awaitAllDone();

        assertEquals(3, attempts.get());
        assertMovedOnce("3.00", 1);
    }

    @Test void deadLetterTopicHasAPartitionForEveryPacketPartition() {
        assertEquals(kafka.partitionsFor(topic).size(), kafka.partitionsFor(deadLetterTopic).size());
    }

    @Test void malformedUploadIsRefusedBeforeTheQueue() throws Exception {
        long storedBefore = storedCount();
        MeshPacket junk = new MeshPacket();
        junk.setCiphertext("not base64!");

        assertEquals(400, upload(junk, "bridge").getStatusCode().value());
        assertEquals(400, upload(payment("1.00"), "b".repeat(256)).getStatusCode().value());
        assertEquals(storedBefore, storedCount());
    }
}
