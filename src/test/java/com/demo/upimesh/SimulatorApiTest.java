package com.demo.upimesh;

import com.demo.upimesh.model.*;
import com.demo.upimesh.service.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import java.math.BigDecimal;
import java.util.Map;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:apiTests")
class SimulatorApiTest {
    @Autowired TestRestTemplate http;
    @Autowired DemoService demo;
    @Autowired MeshSimulatorService mesh;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @BeforeEach void resetNodes() {
        mesh.resetMesh();
        mesh.getDevices().forEach(d -> mesh.configure(d.getDeviceId(), true, d.getDeviceId().equals("phone-bridge")));
    }

    @Test void rejectionResponseMatchesLedgerAndBalances() throws Exception {
        var before = accounts.findById("alice@demo").orElseThrow().getBalance();
        var receiverBefore = accounts.findById("bob@demo").orElseThrow().getBalance();
        var packet = demo.createPacket("alice@demo", "bob@demo", before.add(BigDecimal.ONE), "1234", 5);
        var result = http.postForEntity("/api/bridge/ingest", packet, Map.class);
        assertEquals(422, result.getStatusCode().value());
        assertEquals("REJECTED", result.getBody().get("outcome"));
        var id = ((Number) result.getBody().get("transactionId")).longValue();
        assertEquals(Transaction.Status.REJECTED, transactions.findById(id).orElseThrow().getStatus());
        assertEquals(before, accounts.findById("alice@demo").orElseThrow().getBalance());
        assertEquals(receiverBefore, accounts.findById("bob@demo").orElseThrow().getBalance());
    }

    @Test void invalidComposeReturns400AndDoesNotInject() {
        var result = http.postForEntity("/api/demo/send", Map.of("senderVpa", "alice@demo",
                "receiverVpa", "bob@demo", "amount", -1, "pin", "1234"), Map.class);
        assertEquals(400, result.getStatusCode().value());
        assertEquals(0, mesh.getDevice("phone-alice").packetCount());
    }

    @Test void disconnectedBridgeAndInternetToggleControlDelivery() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.ONE, "1234", 9);
        mesh.inject("phone-alice", packet);
        http.put("/api/mesh/nodes/phone-bridge", Map.of("connected", false, "hasInternet", true));
        assertEquals(3, mesh.gossipOnce().transfers());
        assertTrue(mesh.collectBridgeUploads().isEmpty());
        http.put("/api/mesh/nodes/phone-bridge", Map.of("connected", true, "hasInternet", false));
        mesh.gossipOnce();
        assertTrue(mesh.collectBridgeUploads().isEmpty());
        http.put("/api/mesh/nodes/phone-bridge", Map.of("connected", true, "hasInternet", true));
        var upload = mesh.collectBridgeUploads().get(0);
        assertEquals(1, upload.packet().getHopCount());
        assertEquals(8, upload.packet().getTtl());
        var before = accounts.findById("alice@demo").orElseThrow().getBalance();
        long ledgerBefore = transactions.count();
        http.postForEntity("/api/mesh/flush", null, Map.class);
        http.postForEntity("/api/mesh/flush", null, Map.class);
        assertEquals(ledgerBefore + 1, transactions.count());
        assertEquals(before.subtract(BigDecimal.ONE), accounts.findById("alice@demo").orElseThrow().getBalance());
        http.postForEntity("/api/mesh/reset", null, Map.class);
        assertEquals("DUPLICATE_DROPPED", http.postForEntity("/api/bridge/ingest", packet, Map.class).getBody().get("outcome"));
    }

    @Test void zeroTtlCannotReachBridgeAndDashboardIsServed() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.ONE, "1234", 0);
        mesh.inject("phone-alice", packet);
        assertEquals(0, mesh.gossipOnce().transfers());
        assertTrue(mesh.collectBridgeUploads().isEmpty());
        assertEquals(200, http.getForEntity("/", String.class).getStatusCode().value());
        assertEquals(5, ((Number) http.getForObject("/api/dashboard", Map.class).get("activeNodes")).intValue());
    }

    @Test void meshStateReportsOnlyObservedLastRoundTransfersAndResetClearsThem() throws Exception {
        var initial = http.getForObject("/api/mesh/state", Map.class);
        assertEquals(false, initial.get("hasObservedRound"));
        assertEquals(List.of(), initial.get("lastRoundTransfers"));
        var balancesBefore = accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList();
        long ledgerBefore = transactions.count();
        mesh.configure("phone-stranger1", false, false);
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.ONE, "1234", 5);
        mesh.inject("phone-alice", packet);
        assertEquals(3, mesh.gossipOnce().transfers());
        var state = http.getForObject("/api/mesh/state", Map.class);
        assertEquals(true, state.get("hasObservedRound"));
        assertEquals(3, ((Number) state.get("lastRoundTransferCount")).intValue());
        var transfers = (List<Map<String, Object>>) state.get("lastRoundTransfers");
        assertEquals(3, transfers.size());
        assertEquals(List.of("phone-bridge", "phone-stranger2", "phone-stranger3"),
                transfers.stream().map(t -> (String) t.get("to")).toList());
        assertTrue(transfers.stream().allMatch(t -> t.get("from").equals("phone-alice")
                && t.get("packetId").equals(packet.getPacketId().substring(0, 8))));
        assertEquals(0, mesh.gossipOnce().transfers());
        assertEquals(0, ((Number) http.getForObject("/api/mesh/state", Map.class)
                .get("lastRoundTransferCount")).intValue());
        http.postForEntity("/api/mesh/reset", null, Map.class);
        assertEquals(false, http.getForObject("/api/mesh/state", Map.class).get("hasObservedRound"));
        assertEquals(ledgerBefore, transactions.count());
        assertEquals(balancesBefore, accounts.findAll().stream().map(a -> List.of(a.getVpa(), a.getBalance())).toList());
    }

    @Test void dashboardTracksPendingSettlementAndDuplicateAttemptsWithoutDoubleCountingValue() {
        var before = http.getForObject("/api/dashboard", Map.class);
        var journalBefore = (Map<?, ?>) before.get("journal");
        var attemptsBefore = (Map<?, ?>) journalBefore.get("attempts");
        long duplicateBefore = attemptsBefore.containsKey("DUPLICATE_DROPPED")
                ? ((Number) attemptsBefore.get("DUPLICATE_DROPPED")).longValue() : 0;
        BigDecimal balanceBefore = accounts.findAll().stream().map(Account::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var send = http.postForEntity("/api/demo/send", Map.of("senderVpa", "alice@demo",
                "receiverVpa", "bob@demo", "amount", 25, "pin", "1234"), Map.class);
        assertEquals(200, send.getStatusCode().value());
        var pending = (Map<?, ?>) http.getForObject("/api/dashboard", Map.class).get("journal");
        assertEquals(((Number) journalBefore.get("pending")).intValue() + 1, ((Number) pending.get("pending")).intValue());
        http.postForEntity("/api/mesh/gossip", null, Map.class);
        http.postForEntity("/api/mesh/flush", null, Map.class);
        http.postForEntity("/api/mesh/flush", null, Map.class);
        var after = http.getForObject("/api/dashboard", Map.class);
        var journalAfter = (Map<?, ?>) after.get("journal");
        assertEquals(((Number) before.get("settled")).intValue() + 1, ((Number) after.get("settled")).intValue());
        assertEquals(0, new BigDecimal(before.get("settledValue").toString()).add(new BigDecimal("25"))
                .compareTo(new BigDecimal(after.get("settledValue").toString())));
        assertEquals(journalBefore.get("pending"), journalAfter.get("pending"));
        assertEquals(duplicateBefore + 1, ((Number) ((Map<?, ?>) journalAfter.get("attempts")).get("DUPLICATE_DROPPED")).longValue());
        assertEquals(balanceBefore, accounts.findAll().stream().map(Account::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add));
        String html = http.getForObject("/", String.class);
        assertTrue(html.contains("id=\"summary\""));
        assertTrue(html.contains("Educational simulation"));
        assertTrue(html.contains("/dashboard.js"));
        assertEquals(200, http.getForEntity("/dashboard.js", String.class).getStatusCode().value());
    }
}
