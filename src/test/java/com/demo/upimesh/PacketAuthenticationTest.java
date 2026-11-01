package com.demo.upimesh;

import com.demo.upimesh.crypto.*;
import com.demo.upimesh.model.*;
import com.demo.upimesh.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PacketAuthenticationTest {
    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired HybridCryptoService crypto;
    @Autowired ServerKeyHolder serverKey;
    @Autowired DemoSenderKeys senderKeys;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;
    @Autowired IdempotencyService idempotency;
    @Autowired MeshSimulatorService mesh;

    private Map<String, BigDecimal> balances() {
        Map<String, BigDecimal> result = new TreeMap<>();
        accounts.findAll().forEach(a -> result.put(a.getVpa(), a.getBalance()));
        return result;
    }

    private void rejectsWithoutSettlement(MeshPacket packet, String reason) {
        var before = balances();
        long count = transactions.count();
        var result = bridge.ingest(packet, "test-bridge", 0);
        assertEquals("INVALID", result.outcome());
        assertEquals(reason, result.reason());
        assertEquals(before, balances());
        assertEquals(count, transactions.count());
    }

    private MeshPacket signedPacketAt(Instant signedAt) throws Exception {
        var instruction = new PaymentInstruction("alice@demo", "bob@demo", BigDecimal.ONE,
                "demo-only", UUID.randomUUID().toString(), signedAt.toEpochMilli());
        String ciphertext = crypto.encrypt(instruction, serverKey.getPublicKey());
        var packet = new MeshPacket();
        packet.setPacketId(UUID.randomUUID().toString());
        packet.setTtl(5);
        packet.setCreatedAt(signedAt.toEpochMilli());
        packet.setCiphertext(ciphertext);
        packet.setSignature(senderKeys.sign("alice@demo", ciphertext));
        return packet;
    }

    @Test void correctlySignedExpiredPacketDoesNotClaimOrSettle() throws Exception {
        int claimsBefore = idempotency.size();
        rejectsWithoutSettlement(signedPacketAt(Instant.now().minus(Duration.ofDays(2))), "stale_packet");
        assertEquals(claimsBefore, idempotency.size());
    }

    @Test void correctlySignedFutureDatedPacketDoesNotClaimOrSettle() throws Exception {
        int claimsBefore = idempotency.size();
        rejectsWithoutSettlement(signedPacketAt(Instant.now().plus(Duration.ofMinutes(10))), "future_dated");
        assertEquals(claimsBefore, idempotency.size());
    }

    @Test void publicKeyEncryptionAloneCannotImpersonateAlice() throws Exception {
        var instruction = new PaymentInstruction("alice@demo", "bob@demo", BigDecimal.TEN,
                "not-a-credential", UUID.randomUUID().toString(), System.currentTimeMillis());
        MeshPacket forged = new MeshPacket();
        forged.setCiphertext(crypto.encrypt(instruction, serverKey.getPublicKey()));
        rejectsWithoutSettlement(forged, "invalid_signature");
    }

    @Test void wrongSenderSignatureIsRejectedAndDoesNotPoisonValidPacket() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        String valid = packet.getSignature();
        packet.setSignature(senderKeys.sign("bob@demo", packet.getCiphertext()));
        rejectsWithoutSettlement(packet, "invalid_signature");
        packet.setSignature(valid);
        assertEquals("SETTLED", bridge.ingest(packet, "test-bridge", 0).outcome());
    }

    @Test void copiedSignatureCannotAuthorizeNewCiphertext() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        var other = demo.createPacket("alice@demo", "bob@demo", BigDecimal.ONE, "1234", 5);
        packet.setSignature(other.getSignature());
        rejectsWithoutSettlement(packet, "invalid_signature");
    }

    @Test void malformedSignatureFailsClosed() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        packet.setSignature("not-base64!");
        rejectsWithoutSettlement(packet, "invalid_signature");
    }

    @Test void replayAfterCacheClearAndBase64ReencodingDoesNotMoveBalances() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        assertEquals("SETTLED", bridge.ingest(packet, "test-bridge", 0).outcome());
        var before = balances();
        long count = transactions.count();
        idempotency.clear();
        packet.setCiphertext(Base64.getEncoder().withoutPadding().encodeToString(
                Base64.getDecoder().decode(packet.getCiphertext())));
        assertEquals("DUPLICATE_DROPPED", bridge.ingest(packet, "repeat", 0).outcome());
        assertEquals(before, balances());
        assertEquals(count, transactions.count());
    }

    @Test void gossipPreservesSenderSignature() throws Exception {
        mesh.resetMesh();
        var packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.ONE, "1234", 5);
        mesh.inject("phone-alice", packet);
        mesh.gossipOnce();
        var upload = mesh.collectBridgeUploads().get(0);
        assertEquals(packet.getSignature(), upload.packet().getSignature());
        assertEquals("SETTLED", bridge.ingest(upload.packet(), upload.bridgeNodeId(), 1).outcome());
        mesh.resetMesh();
    }
}
