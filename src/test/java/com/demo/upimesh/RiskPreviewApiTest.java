package com.demo.upimesh;

import com.demo.upimesh.model.*;
import com.demo.upimesh.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:riskPreviewTests")
class RiskPreviewApiTest {
    @Autowired TestRestTemplate http;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    @Autowired SimulationJournal journal;
    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired RiskModelService model;

    private Map<String, BigDecimal> balances() {
        var result = new TreeMap<String, BigDecimal>(); accounts.findAll().forEach(a -> result.put(a.getVpa(), a.getBalance())); return result;
    }
    private Map<?, ?> preview(String sender, String receiver, int amount) {
        var result = http.postForEntity("/api/risk/preview", Map.of("senderVpa", sender, "receiverVpa", receiver, "amount", amount), Map.class);
        assertEquals(200, result.getStatusCode().value()); assertEquals("no-store", result.getHeaders().getCacheControl()); return result.getBody();
    }
    @Test void previewUsesActualBalanceAndPriorSendsAndDoesNotMutatePayments() {
        var packet = new MeshPacket(); packet.setPacketId(UUID.randomUUID().toString()); journal.injected(packet, "bob@demo");
        int countBefore = journal.recentCount("bob@demo");
        var before = balances(); long ledgerBefore = transactions.count(); var journalBefore = journal.snapshot();
        var result = preview("bob@demo", "alice@demo", 100);
        var features = (Map<?, ?>) result.get("features"); var assessment = (Map<?, ?>) result.get("assessment");
        double ratio = 100 / before.get("bob@demo").doubleValue();
        assertEquals(100, ((Number) features.get("amount")).intValue());
        assertEquals(ratio, ((Number) features.get("balanceRatio")).doubleValue(), 1e-12);
        assertEquals(countBefore, ((Number) features.get("recentCount")).intValue());
        assertEquals(model.assess(100, ratio, countBefore).score(), ((Number) assessment.get("score")).doubleValue(), 1e-12);
        preview("bob@demo", "alice@demo", 100);
        assertEquals(before, balances()); assertEquals(ledgerBefore, transactions.count());
        assertEquals(countBefore, journal.recentCount("bob@demo")); assertEquals(journalBefore, journal.snapshot());
    }
    @Test void missingAndInvalidInputsReturn400() {
        for (var body : List.of(Map.of(), Map.of("senderVpa", "alice@demo", "receiverVpa", "bob@demo"),
                Map.of("senderVpa", "unknown", "receiverVpa", "bob@demo", "amount", 100),
                Map.of("senderVpa", "alice@demo", "receiverVpa", "alice@demo", "amount", 100),
                Map.of("senderVpa", "alice@demo", "receiverVpa", "bob@demo", "amount", -1),
                Map.of("senderVpa", "alice@demo", "receiverVpa", "bob@demo", "amount", 1.001))) {
            assertEquals(400, http.postForEntity("/api/risk/preview", body, Map.class).getStatusCode().value());
        }
        var headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        assertEquals(400, http.postForEntity("/api/risk/preview",
                new org.springframework.http.HttpEntity<>("null", headers), Map.class).getStatusCode().value());
    }
    @Test void zeroBalanceHasNoInventedRatioOrLowRiskScore() {
        var account = accounts.findById("dave@demo").orElseThrow(); BigDecimal original = account.getBalance();
        try {
            account.setBalance(BigDecimal.ZERO); accounts.save(account);
            var result = preview("dave@demo", "alice@demo", 10);
            assertNull(((Map<?, ?>) result.get("features")).get("balanceRatio"));
            var assessment = (Map<?, ?>) result.get("assessment");
            assertEquals("unavailable", assessment.get("status")); assertNull(assessment.get("score"));
        } finally { var current = accounts.findById("dave@demo").orElseThrow(); current.setBalance(original); accounts.save(current); }
    }
    @Test void elevatedPreviewDoesNotRejectValidPaymentAndDoesNotApproveInsufficientFunds() throws Exception {
        for (int i = 0; i < 30; i++) { var packet = new MeshPacket(); packet.setPacketId(UUID.randomUUID().toString()); journal.injected(packet, "carol@demo"); }
        var assessment = (Map<?, ?>) preview("carol@demo", "bob@demo", 10).get("assessment");
        assertEquals("ELEVATED", assessment.get("category"));
        var before = balances(); long count = transactions.count();
        var packet = demo.createPacket("carol@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        assertEquals("SETTLED", bridge.ingest(packet, "preview-test", 0).outcome());
        assertEquals("DUPLICATE_DROPPED", bridge.ingest(packet, "repeat", 0).outcome());
        assertEquals(count + 1, transactions.count());
        assertEquals(before.get("carol@demo").subtract(BigDecimal.TEN), balances().get("carol@demo"));
        assertEquals(before.get("bob@demo").add(BigDecimal.TEN), balances().get("bob@demo"));
        var after = balances();
        preview("carol@demo", "bob@demo", 100000);
        var rejected = demo.createPacket("carol@demo", "bob@demo", new BigDecimal("100000"), "1234", 5);
        assertEquals("REJECTED", bridge.ingest(rejected, "preview-test", 0).outcome()); assertEquals(after, balances());
    }
}
