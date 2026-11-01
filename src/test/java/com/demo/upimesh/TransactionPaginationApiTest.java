package com.demo.upimesh;

import com.demo.upimesh.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:paginationTests;DB_CLOSE_DELAY=-1")
class TransactionPaginationApiTest {
    @Autowired TestRestTemplate http;
    @Autowired TransactionRepository transactions;
    @Autowired AccountRepository accounts;

    @Test void pagesFullLedgerNewestFirstWithoutChangingAccountsOrRecords() {
        List<Long> inserted = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            Transaction tx = new Transaction();
            tx.setPacketHash(String.format("%064x", i + 1));
            tx.setSenderVpa("alice@demo");
            tx.setReceiverVpa("bob@demo");
            tx.setAmount(BigDecimal.ONE);
            tx.setSignedAt(Instant.parse("2026-10-20T00:00:00Z"));
            tx.setSettledAt(Instant.parse("2026-10-20T00:00:01Z"));
            tx.setBridgeNodeId("bridge-test");
            tx.setHopCount(1);
            tx.setStatus(i % 2 == 0 ? Transaction.Status.SETTLED : Transaction.Status.REJECTED);
            inserted.add(transactions.save(tx).getId());
        }
        inserted.sort(Comparator.reverseOrder());
        var balancesBefore = accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList();
        long ledgerBefore = transactions.count();

        var first = http.getForEntity("/api/transactions/page?page=0", Map.class);
        var second = http.getForEntity("/api/transactions/page?page=1", Map.class);
        var pastEnd = http.getForEntity("/api/transactions/page?page=2", Map.class);
        assertEquals(200, first.getStatusCode().value());
        assertEquals(200, second.getStatusCode().value());
        assertEquals(200, pastEnd.getStatusCode().value());
        assertEquals(20, ((Number) first.getBody().get("pageSize")).intValue());
        assertEquals(23, ((Number) first.getBody().get("totalItems")).intValue());
        assertEquals(2, ((Number) first.getBody().get("totalPages")).intValue());
        assertEquals(0, ((Number) first.getBody().get("page")).intValue());
        assertEquals(1, ((Number) second.getBody().get("page")).intValue());
        assertEquals(inserted.subList(0, 20), ids(first.getBody()));
        assertEquals(inserted.subList(20, 23), ids(second.getBody()));
        assertEquals(1, ((Number) pastEnd.getBody().get("page")).intValue());
        assertEquals(inserted.subList(20, 23), ids(pastEnd.getBody()));
        assertEquals(inserted.subList(0, 20), ids(Map.of("items", http.getForObject("/api/transactions", List.class))));
        assertEquals(400, http.getForEntity("/api/transactions/page?page=-1", Map.class).getStatusCode().value());
        assertEquals(ledgerBefore, transactions.count());
        assertEquals(balancesBefore, accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList());
    }

    private static List<Long> ids(Map<?, ?> page) {
        return ((List<Map<String, Object>>) page.get("items")).stream()
                .map(row -> ((Number) row.get("id")).longValue()).toList();
    }
}
