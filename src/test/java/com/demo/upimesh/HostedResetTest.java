package com.demo.upimesh;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.HostedResetService;
import com.demo.upimesh.service.IdempotencyService;
import com.demo.upimesh.service.MeshSimulatorService;
import com.demo.upimesh.service.SimulationJournal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The optional sandbox reset restores the seeded state and the simulator keeps working after it. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:hostedReset")
class HostedResetTest {
    @Autowired HostedResetService reset;
    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired MeshSimulatorService mesh;
    @Autowired SimulationJournal journal;
    @Autowired IdempotencyService idempotency;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @Test void resetRestoresSeededStateAndNewPaymentsStillSettle() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("40.00"), "1234", 5);
        mesh.inject("phone-alice", packet);
        mesh.configure("phone-stranger1", false, false);
        assertEquals("SETTLED", bridge.ingest(packet, "bridge", 1).outcome());
        assertEquals(new BigDecimal("4960.00"), accounts.findById("alice@demo").orElseThrow().getBalance());

        reset.resetNow();

        assertEquals(0, transactions.count());
        assertEquals(4, accounts.count());
        assertEquals(new BigDecimal("5000.00"), accounts.findById("alice@demo").orElseThrow().getBalance());
        assertEquals(new BigDecimal("1000.00"), accounts.findById("bob@demo").orElseThrow().getBalance());
        assertEquals(0, idempotency.size());
        assertEquals(0L, ((Number) journal.snapshot().get("injected")).longValue());
        assertEquals(5, mesh.getDevices().size());
        assertEquals(0, mesh.getDevice("phone-alice").packetCount());
        assertEquals(true, mesh.getDevice("phone-stranger1").isConnected());

        var next = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("10.00"), "1234", 5);
        assertEquals("SETTLED", bridge.ingest(next, "bridge", 1).outcome());
        assertEquals(new BigDecimal("4990.00"), accounts.findById("alice@demo").orElseThrow().getBalance());
    }
}
