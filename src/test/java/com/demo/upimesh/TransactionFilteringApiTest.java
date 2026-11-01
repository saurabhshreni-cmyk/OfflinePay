package com.demo.upimesh;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.Transaction;
import com.demo.upimesh.model.TransactionRepository;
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
        properties = "spring.datasource.url=jdbc:h2:mem:filterTests;DB_CLOSE_DELAY=-1")
class TransactionFilteringApiTest {
    @Autowired TestRestTemplate http;
    @Autowired TransactionRepository transactions;
    @Autowired AccountRepository accounts;

    @Test void filtersBeforePagingAndPreservesLedgerAndBalances() {
        List<Transaction> inserted = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Transaction tx = new Transaction();
            tx.setPacketHash(String.format("%064x", 1000 + i));
            tx.setSenderVpa(i % 2 == 0 ? "Alice@Test" : "carol@demo");
            tx.setReceiverVpa(i % 3 == 0 ? "alice@demo" : "bob@demo");
            tx.setAmount(BigDecimal.ONE);
            tx.setSignedAt(Instant.parse("2026-10-20T00:00:00Z"));
            tx.setSettledAt(Instant.parse("2026-10-20T00:00:01Z"));
            tx.setBridgeNodeId("bridge-test");
            tx.setHopCount(1);
            tx.setStatus(i % 2 == 0 ? Transaction.Status.SETTLED : Transaction.Status.REJECTED);
            inserted.add(transactions.save(tx));
        }
        inserted.sort(Comparator.comparing(Transaction::getId).reversed());
        var balances = accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList();
        long count = transactions.count();

        assertPages("status=SETTLED", inserted.stream().filter(t -> t.getStatus() == Transaction.Status.SETTLED).toList());
        assertPages("account=ALICE", inserted.stream().filter(t -> t.getSenderVpa().toLowerCase().contains("alice")
                || t.getReceiverVpa().toLowerCase().contains("alice")).toList());
        assertPages("status=REJECTED&account=alice", inserted.stream().filter(t -> t.getStatus() == Transaction.Status.REJECTED
                && t.getReceiverVpa().contains("alice")).toList());
        var empty = page("status=REJECTED&account=none");
        assertEquals(0, ((Number) empty.get("totalItems")).intValue());
        assertEquals(0, ((Number) empty.get("totalPages")).intValue());
        assertEquals(List.of(), ids(empty));
        assertEquals(0, ((Number) empty.get("page")).intValue());
        assertEquals(0, ((Number) page("account=%25").get("totalItems")).intValue());
        assertEquals(0, ((Number) page("account=_").get("totalItems")).intValue());
        assertEquals(400, http.getForEntity("/api/transactions/page?page=-1", Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/page?status=UNKNOWN", Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/page?account=" + "x".repeat(101), Map.class).getStatusCode().value());
        assertEquals(400, http.getForEntity("/api/transactions/page?page=oops", Map.class).getStatusCode().value());
        assertEquals(count, transactions.count());
        assertEquals(balances, accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList());
    }

    private void assertPages(String filters, List<Transaction> expected) {
        var ids = expected.stream().map(Transaction::getId).toList();
        var first = page(filters);
        var second = page("page=1&" + filters);
        var clamped = page("page=99&" + filters);
        int totalPages = (expected.size() + 19) / 20;
        assertEquals(expected.size(), ((Number) first.get("totalItems")).intValue());
        assertEquals(totalPages, ((Number) first.get("totalPages")).intValue());
        assertEquals(ids.subList(0, Math.min(20, ids.size())), ids(first));
        if (totalPages > 1) assertEquals(ids.subList(20, Math.min(40, ids.size())), ids(second));
        assertEquals(totalPages - 1, ((Number) clamped.get("page")).intValue());
        assertEquals(ids.subList((totalPages - 1) * 20, ids.size()), ids(clamped));
    }

    private Map<?, ?> page(String params) {
        var response = http.getForEntity("/api/transactions/page?" + params, Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private static List<Long> ids(Map<?, ?> page) {
        return ((List<Map<String, Object>>) page.get("items")).stream()
                .map(row -> ((Number) row.get("id")).longValue()).toList();
    }
}
