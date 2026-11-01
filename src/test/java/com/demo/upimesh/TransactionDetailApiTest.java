package com.demo.upimesh;

import com.demo.upimesh.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:detailTests;DB_CLOSE_DELAY=-1")
class TransactionDetailApiTest {
    @Autowired TestRestTemplate http;
    @Autowired TransactionRepository transactions;
    @Autowired AccountRepository accounts;

    @Test void detailIsScopedReadOnlyAndOmitsInternalPacketFields() {
        Transaction tx = new Transaction();
        tx.setPacketHash("a".repeat(64));
        tx.setSenderVpa("alice@demo");
        tx.setReceiverVpa("bob@demo");
        tx.setAmount(new BigDecimal("12.34"));
        tx.setSignedAt(Instant.parse("2026-10-20T00:00:00Z"));
        tx.setSettledAt(Instant.parse("2026-10-20T00:00:03Z"));
        tx.setBridgeNodeId("phone-bridge");
        tx.setHopCount(2);
        tx.setStatus(Transaction.Status.REJECTED);
        long id = transactions.save(tx).getId();
        long countBefore = transactions.count();
        var balancesBefore = accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList();

        var found = http.getForEntity("/api/transactions/" + id, Map.class);
        assertEquals(200, found.getStatusCode().value());
        assertEquals("no-store", found.getHeaders().getFirst("Cache-Control"));
        Map<?, ?> body = found.getBody();
        assertEquals(Set.of("id", "senderVpa", "receiverVpa", "amount", "signedAt",
                "processedAt", "status", "bridgeNodeId", "hopCount"), body.keySet());
        assertEquals(id, ((Number) body.get("id")).longValue());
        assertEquals("alice@demo", body.get("senderVpa"));
        assertEquals("bob@demo", body.get("receiverVpa"));
        assertEquals(0, new BigDecimal(body.get("amount").toString()).compareTo(new BigDecimal("12.34")));
        assertEquals("2026-10-20T00:00:00Z", body.get("signedAt"));
        assertEquals("2026-10-20T00:00:03Z", body.get("processedAt"));
        assertEquals("REJECTED", body.get("status"));
        assertEquals("phone-bridge", body.get("bridgeNodeId"));
        assertEquals(2, ((Number) body.get("hopCount")).intValue());
        assertFalse(found.toString().contains(tx.getPacketHash()));

        Set<String> summaryFields = Set.of("id", "senderVpa", "receiverVpa", "amount",
                "signedAt", "settledAt", "status", "bridgeNodeId", "hopCount");
        var latest = http.getForEntity("/api/transactions", List.class);
        var paged = http.getForEntity("/api/transactions/page?page=0", Map.class);
        assertEquals(200, latest.getStatusCode().value());
        assertEquals(200, paged.getStatusCode().value());
        var latestRow = (Map<?, ?>) latest.getBody().get(0);
        var pagedRow = (Map<?, ?>) ((List<?>) paged.getBody().get("items")).get(0);
        assertEquals(summaryFields, latestRow.keySet());
        assertEquals(summaryFields, pagedRow.keySet());
        assertEquals(id, ((Number) latestRow.get("id")).longValue());
        assertEquals(id, ((Number) pagedRow.get("id")).longValue());
        assertEquals(tx.getSettledAt().toString(), pagedRow.get("settledAt"));
        assertFalse(latest.toString().contains(tx.getPacketHash()));
        assertFalse(paged.toString().contains(tx.getPacketHash()));

        assertEquals(404, http.getForEntity("/api/transactions/999999", Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/0", Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/-1", Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/not-an-id", Map.class).getStatusCode().value());
        assertEquals(countBefore, transactions.count());
        assertEquals(balancesBefore, accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList());
    }
}
