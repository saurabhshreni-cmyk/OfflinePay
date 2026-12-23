package com.demo.upimesh.kafka;

import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.Transaction;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.IdempotencyService;
import com.demo.upimesh.service.MeshSimulatorService;
import com.demo.upimesh.service.PacketIntake;
import com.demo.upimesh.service.SettlementService;
import com.demo.upimesh.service.SimulationJournal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

/** The "kafka" profile against a real broker. Needs Docker; skipped when Docker is not available. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:kafkaTests;DB_CLOSE_DELAY=-1")
@ActiveProfiles("kafka")
@Testcontainers(disabledWithoutDocker = true)
class KafkaSettlementTest {
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.9.2");

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired DemoService demo;
    @Autowired PacketIntake intake;
    @Autowired HybridCryptoService crypto;
    @Autowired MeshSimulatorService mesh;
    @Autowired SimulationJournal journal;
    @Autowired IdempotencyService idempotency;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Value("${offlinepay.kafka.topic}") String topic;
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

    private Map<TopicPartition, Long> stored() {
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
            for (int p = 0; p < KafkaConfig.PARTITIONS; p++) latest.put(new TopicPartition(topic, p), OffsetSpec.latest());
            Map<TopicPartition, Long> ends = new HashMap<>();
            admin.listOffsets(latest).all().get().forEach((tp, info) -> ends.put(tp, info.offset()));
            return ends;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private long storedCount() { return stored().values().stream().mapToLong(Long::longValue).sum(); }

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

    private List<ConsumerRecord<String, String>> messagesFor(String key) {
        try (var reader = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringDeserializer(), new StringDeserializer())) {
            Map<TopicPartition, Long> ends = stored();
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

    @Test void failedSettlementIsNotCommittedAndIsDeliveredAgain() throws Exception {
        AtomicBoolean databaseDown = new AtomicBoolean(true);
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(call -> {
            attempts.incrementAndGet();
            if (databaseDown.get()) throw new DataAccessResourceFailureException("database down (test)");
            return call.callRealMethod();
        }).when(settlement).settle(any(), anyString(), anyString(), anyInt());

        intake.submit(payment("4.00"), "bridge", 1);
        // Spring's default handler skips a message after 10 tries, so go past that.
        Awaitility.await().atMost(WAIT).until(() -> attempts.get() > 10);

        assertEquals(1, storedCount() - committedCount(), "the failed message must stay uncommitted");
        assertMovedOnce("0.00", 0);
        assertEquals(Map.of(), journal.snapshot().get("attempts"), "a failed try is not a result");

        databaseDown.set(false);
        awaitAllDone();
        assertMovedOnce("4.00", 1);
    }

    /** As when another worker holds the claim and has not settled yet: dropping the copy could lose the payment. */
    @Test void claimedPacketWithoutLedgerRowIsNotDropped() throws Exception {
        MeshPacket packet = payment("7.00");
        String hash = crypto.hashCiphertext(packet.getCiphertext());
        assertTrue(idempotency.claim(hash));
        intake.submit(packet, "bridge", 1);

        Awaitility.await().during(Duration.ofSeconds(3)).atMost(WAIT)
                .untilAsserted(() -> assertEquals(1, storedCount() - committedCount(), "must stay uncommitted"));
        assertMovedOnce("0.00", 0);

        idempotency.release(hash);
        awaitAllDone();
        assertMovedOnce("7.00", 1);
    }

    @Test void badPacketsDoNotMoveMoneyOrBlockTheNextPayment() throws Exception {
        MeshPacket forged = payment("5.00");
        forged.setSignature("bm90LWEtc2lnbmF0dXJl");
        String key = crypto.hashCiphertext(forged.getCiphertext());
        intake.submit(forged, "bridge", 1);
        kafka.send(topic, key, "not json").get();

        awaitAllDone();
        assertMovedOnce("0.00", 0);
        intake.submit(payment("6.00"), "bridge", 1);
        awaitAllDone();
        assertMovedOnce("6.00", 1);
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
