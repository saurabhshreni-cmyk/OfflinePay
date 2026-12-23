package com.demo.upimesh.kafka;

import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.MeshSimulatorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The "kafka" profile when neither Kafka nor Redis answers (nothing listens on port 1). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:kafkaDown;DB_CLOSE_DELAY=-1",
        "spring.kafka.bootstrap-servers=127.0.0.1:1",
        "spring.kafka.admin.fail-fast=false",
        "spring.kafka.admin.operation-timeout=1s",
        "spring.kafka.admin.properties.default.api.timeout.ms=1000",
        "spring.kafka.admin.properties.request.timeout.ms=1000",
        "spring.kafka.listener.auto-startup=false",
        "spring.data.redis.port=1"})
@ActiveProfiles("kafka")
class KafkaDownTest {
    @Autowired DemoService demo;
    @Autowired MeshSimulatorService mesh;
    @Autowired TransactionRepository transactions;
    @Autowired TestRestTemplate http;

    @Test void uploadsAnswer503AndThePhoneKeepsThePacket() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        mesh.inject("phone-bridge", packet);

        var direct = http.postForEntity("/api/bridge/ingest", packet, Map.class);
        var flush = http.postForEntity("/api/mesh/flush", null, Map.class);

        assertEquals(503, direct.getStatusCode().value());
        assertEquals("QUEUE_UNAVAILABLE", direct.getBody().get("outcome"));
        assertEquals(503, flush.getStatusCode().value());
        assertTrue(flush.getBody().get("message").toString().contains("upload again"));
        assertEquals(0, transactions.count());
        assertTrue(mesh.getDevice("phone-bridge").holds(packet.getPacketId()));
    }
}
