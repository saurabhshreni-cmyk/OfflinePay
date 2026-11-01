package com.demo.upimesh;

import com.demo.upimesh.crypto.DemoSenderKeys;
import com.demo.upimesh.model.Account;
import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.DemoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Distinct payments delivered at the same instant must each settle (or be rejected for
 * funds) exactly once, with exact totals. Each test uses its own freshly created accounts,
 * so it does not depend on state left by other tests.
 */
@SpringBootTest
class SettlementReliabilityTest {
    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired DemoSenderKeys senderKeys;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    private String newAccount(String balance) throws Exception {
        String vpa = "t" + UUID.randomUUID().toString().substring(0, 8) + "@demo";
        accounts.save(new Account(vpa, "Test", new BigDecimal(balance)));
        senderKeys.register(vpa);
        return vpa;
    }

    private BigDecimal balance(String vpa) {
        return accounts.findById(vpa).orElseThrow().getBalance();
    }

    private List<String> deliverConcurrently(List<MeshPacket> packets) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(packets.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (MeshPacket packet : packets) {
                futures.add(pool.submit(() -> {
                    start.await();
                    var result = bridge.ingest(packet, "race-bridge", 1);
                    return result.outcome() + (result.reason() == null ? "" : ":" + result.reason());
                }));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> future : futures) outcomes.add(future.get(30, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void distinctConcurrentPaymentsFromOneSenderAllSettleWithExactTotals() throws Exception {
        String sender = newAccount("1000.00");
        String receiver = newAccount("0.00");
        List<MeshPacket> packets = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            packets.add(demo.createPacket(sender, receiver, new BigDecimal("10.00"), "1234", 5));
        }
        long txBefore = transactions.count();

        List<String> outcomes = deliverConcurrently(packets);

        assertEquals(12, outcomes.stream().filter("SETTLED"::equals).count(), outcomes.toString());
        assertEquals(new BigDecimal("880.00"), balance(sender));
        assertEquals(new BigDecimal("120.00"), balance(receiver));
        assertEquals(txBefore + 12, transactions.count());
    }

    @Test void concurrentPaymentsFromDifferentSendersConserveTotalValue() throws Exception {
        String a = newAccount("500.00");
        String b = newAccount("500.00");
        String c = newAccount("0.00");
        List<MeshPacket> packets = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            packets.add(demo.createPacket(a, c, new BigDecimal("5.00"), "1234", 5));
            packets.add(demo.createPacket(b, a, new BigDecimal("7.00"), "1234", 5));
        }

        List<String> outcomes = deliverConcurrently(packets);

        assertEquals(12, outcomes.stream().filter("SETTLED"::equals).count(), outcomes.toString());
        assertEquals(new BigDecimal("1000.00"), balance(a).add(balance(b)).add(balance(c)));
        assertEquals(new BigDecimal("30.00"), balance(c));
        assertEquals(new BigDecimal("512.00"), balance(a));
        assertEquals(new BigDecimal("458.00"), balance(b));
    }

    @Test void concurrentInsufficientFundsRaceNeverOverdrawsTheSender() throws Exception {
        String sender = newAccount("100.00");
        String receiver = newAccount("0.00");
        List<MeshPacket> packets = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            packets.add(demo.createPacket(sender, receiver, new BigDecimal("30.00"), "1234", 5));
        }

        List<String> outcomes = deliverConcurrently(packets);

        assertEquals(3, outcomes.stream().filter("SETTLED"::equals).count(), outcomes.toString());
        assertEquals(3, outcomes.stream().filter("REJECTED:insufficient_funds"::equals).count(), outcomes.toString());
        assertEquals(new BigDecimal("10.00"), balance(sender));
        assertEquals(new BigDecimal("90.00"), balance(receiver));
        assertTrue(balance(sender).signum() >= 0);
    }
}
