package com.demo.upimesh;

import com.demo.upimesh.model.*;
import com.demo.upimesh.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import java.math.BigDecimal;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:riskUnavailableTests",
        "offlinepay.risk.model=classpath:no-such-model.json"})
class RiskPreviewUnavailableTest {
    @Autowired TestRestTemplate http;
    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @Test void modelOutageLeavesPreviewUnavailableAndMandatoryPaymentRulesIntact() throws Exception {
        BigDecimal alice = accounts.findById("alice@demo").orElseThrow().getBalance();
        BigDecimal bob = accounts.findById("bob@demo").orElseThrow().getBalance();
        long count = transactions.count();
        var response = http.postForEntity("/api/risk/preview", Map.of("senderVpa", "alice@demo", "receiverVpa", "bob@demo", "amount", 10), Map.class);
        assertEquals(200, response.getStatusCode().value());
        var assessment = (Map<?, ?>) response.getBody().get("assessment");
        assertEquals("unavailable", assessment.get("status")); assertNull(assessment.get("score")); assertNull(assessment.get("category"));
        assertEquals(count, transactions.count()); assertEquals(alice, accounts.findById("alice@demo").orElseThrow().getBalance());
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        String signature = packet.getSignature(); packet.setSignature(null);
        assertEquals("INVALID", bridge.ingest(packet, "test", 0).outcome()); assertEquals(count, transactions.count());
        packet.setSignature(signature);
        assertEquals("SETTLED", bridge.ingest(packet, "test", 0).outcome());
        assertEquals("DUPLICATE_DROPPED", bridge.ingest(packet, "repeat", 0).outcome());
        assertEquals(count + 1, transactions.count());
        assertEquals(alice.subtract(BigDecimal.TEN), accounts.findById("alice@demo").orElseThrow().getBalance());
        assertEquals(bob.add(BigDecimal.TEN), accounts.findById("bob@demo").orElseThrow().getBalance());
        var rejected = demo.createPacket("alice@demo", "bob@demo", alice.add(BigDecimal.ONE), "1234", 5);
        assertEquals("REJECTED", bridge.ingest(rejected, "test", 0).outcome());
        assertEquals(alice.subtract(BigDecimal.TEN), accounts.findById("alice@demo").orElseThrow().getBalance());
        assertEquals(bob.add(BigDecimal.TEN), accounts.findById("bob@demo").orElseThrow().getBalance());
    }
}
