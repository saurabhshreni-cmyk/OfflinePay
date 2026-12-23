package com.demo.upimesh.service;

import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.crypto.DemoSenderKeys;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.PaymentInstruction;
import com.demo.upimesh.model.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Orchestrates the full server-side pipeline for one inbound packet from a
 * bridge node:
 *
 *   1. Hash the ciphertext.
 *   2. Decrypt the ciphertext with the server's private key.
 *      - If decryption fails: tampered or junk. Reject.
 *   3. Verify the simulated sender signature and freshness.
 *   4. Check the ledger and atomically claim the hash (duplicate protection).
 *   5. Hand off to SettlementService for debit/credit and preserve its outcome.
 */
@Service
public class BridgeIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BridgeIngestionService.class);
    /** Length of the bridge_node_id column in the ledger. */
    private static final int MAX_BRIDGE_NAME_LENGTH = 255;

    private final HybridCryptoService crypto;
    private final PacketClaims claims;
    private final SettlementService settlement;
    private final DemoSenderKeys senderKeys;
    private final TransactionRepository transactions;
    private final SimulationJournal journal;
    private final long maxAgeSeconds;

    /**
     * Settlements run one at a time inside this JVM. The simulator is a single process, so
     * this removes optimistic-lock collisions between distinct payments that touch the same
     * account; the @Version column on Account remains as a second safeguard. A multi-instance
     * deployment would need database-level locking instead.
     */
    private final Object settlementLock = new Object();

    public BridgeIngestionService(HybridCryptoService crypto, PacketClaims claims,
            SettlementService settlement, DemoSenderKeys senderKeys,
            TransactionRepository transactions, SimulationJournal journal,
            @Value("${upi.mesh.packet-max-age-seconds:86400}") long maxAgeSeconds) {
        this.crypto = crypto;
        this.claims = claims;
        this.settlement = settlement;
        this.senderKeys = senderKeys;
        this.transactions = transactions;
        this.journal = journal;
        this.maxAgeSeconds = maxAgeSeconds;
    }

    /** Run an action while no settlement is in progress (used by the hosted-sandbox reset). */
    public void runExclusively(Runnable action) {
        synchronized (settlementLock) { action.run(); }
    }

    public IngestResult ingest(MeshPacket packet, String bridgeNodeId, int hopCount) {
        IngestResult result = process(packet, bridgeNodeId, hopCount);
        journal.record(packet, result, bridgeNodeId, hopCount);
        return result;
    }

    /**
     * Same settlement for a packet read from a queue, except that an unexpected error is thrown and
     * not turned into INVALID. The caller must then keep the message and deliver it again.
     * An INVALID result is not written to the delivery history here: the caller does that once the
     * message is safely in the dead-letter topic.
     */
    public IngestResult ingestQueued(MeshPacket packet, String bridgeNodeId, int hopCount) throws Exception {
        IngestResult result;
        try {
            result = settleOnce(packet, bridgeNodeId, hopCount);
        } catch (IllegalArgumentException e) {
            result = IngestResult.invalid("?", "invalid_packet");
        }
        if ("stale_packet".equals(result.reason()) && transactions.existsByPacketHash(result.packetHash())) {
            // An old copy of a packet that was settled in time is a duplicate, not a bad packet.
            result = IngestResult.duplicate(result.packetHash());
        }
        if ("DUPLICATE_DROPPED".equals(result.outcome()) && !transactions.existsByPacketHash(result.packetHash())) {
            // Someone holds the claim but has not settled. Dropping this copy could lose the payment.
            throw new IllegalStateException("Packet is claimed but not in the ledger yet");
        }
        if (!"INVALID".equals(result.outcome())) journal.record(packet, result, bridgeNodeId, hopCount);
        return result;
    }

    /** Cheap checks that need no decryption. */
    public static boolean isMalformed(MeshPacket packet, String bridgeNodeId, int hopCount) {
        return packet == null || packet.getCiphertext() == null || packet.getCiphertext().length() > 16384
                || hopCount < 0 || hopCount > 64 || isBridgeNameTooLong(bridgeNodeId);
    }

    private static boolean isBridgeNameTooLong(String bridgeNodeId) {
        return bridgeNodeId != null && bridgeNodeId.length() > MAX_BRIDGE_NAME_LENGTH;
    }

    private IngestResult process(MeshPacket packet, String bridgeNodeId, int hopCount) {
        try {
            return settleOnce(packet, bridgeNodeId, hopCount);
        } catch (IllegalArgumentException e) {
            return IngestResult.invalid("?", "invalid_packet");
        } catch (Exception e) {
            log.error("Ingestion error: {}", e.getMessage(), e);
            return IngestResult.invalid("?", "internal_error");
        }
    }

    private IngestResult settleOnce(MeshPacket packet, String bridgeNodeId, int hopCount) throws Exception {
        if (isMalformed(packet, bridgeNodeId, hopCount)) {
            return IngestResult.invalid("?",
                    isBridgeNameTooLong(bridgeNodeId) ? "invalid_bridge_name" : "invalid_packet");
        }
        String packetHash = crypto.hashCiphertext(packet.getCiphertext());

        // ---- Decrypt ----
        PaymentInstruction instruction;
        try {
            instruction = crypto.decrypt(packet.getCiphertext());
        } catch (Exception e) {
            log.warn("Decryption failed for packet {}: {}",
                    packetHash.substring(0, 12) + "...", e.getMessage());
            return IngestResult.invalid(packetHash, "decryption_failed");
        }

        if (!senderKeys.verify(instruction.getSenderVpa(), packet.getCiphertext(), packet.getSignature())) {
            return IngestResult.invalid(packetHash, "invalid_signature");
        }
        if (instruction.getSignedAt() == null) return IngestResult.invalid(packetHash, "invalid_instruction");

        // ---- Freshness check (replay protection) ----
        long ageSeconds = (Instant.now().toEpochMilli() - instruction.getSignedAt()) / 1000;
        if (ageSeconds > maxAgeSeconds) {
            log.warn("Packet {} too old ({}s), rejected",
                    packetHash.substring(0, 12) + "...", ageSeconds);
            return IngestResult.invalid(packetHash, "stale_packet");
        }
        if (ageSeconds < -300) { // small clock-skew tolerance
            return IngestResult.invalid(packetHash, "future_dated");
        }

        // Authenticate before claiming: forged signatures must not poison valid delivery.
        String owner = UUID.randomUUID().toString();
        if (transactions.existsByPacketHash(packetHash) || !claims.claim(packetHash, owner)) {
            return IngestResult.duplicate(packetHash);
        }

        // ---- Settle ----
        Transaction tx;
        try {
            synchronized (settlementLock) {
                tx = settlement.settle(instruction, packetHash, bridgeNodeId, hopCount);
            }
        } catch (RuntimeException | Error failed) {
            // A constraint error is a duplicate only if this packet really is in the ledger.
            boolean alreadyInLedger = false;
            try {
                alreadyInLedger = failed instanceof DataIntegrityViolationException
                        && transactions.existsByPacketHash(packetHash);
            } finally {
                // Otherwise nothing was committed, so free the claim and let a redelivery retry.
                if (!alreadyInLedger) claims.release(packetHash, owner);
            }
            if (alreadyInLedger) return IngestResult.duplicate(packetHash);
            throw failed;
        }
        if (tx.getStatus() == Transaction.Status.REJECTED) {
            return new IngestResult("REJECTED", packetHash, "insufficient_funds", tx.getId());
        }
        return IngestResult.settled(packetHash, tx);
    }

    public record IngestResult(String outcome, String packetHash, String reason, Long transactionId) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult("SETTLED", hash, null, tx.getId());
        }
        public static IngestResult duplicate(String hash) {
            return new IngestResult("DUPLICATE_DROPPED", hash, null, null);
        }
        /** Stored in the queue; not settled yet. */
        public static IngestResult queued(String hash) {
            return new IngestResult("QUEUED", hash, null, null);
        }
        public static IngestResult queueUnavailable(String hash) {
            return new IngestResult("QUEUE_UNAVAILABLE", hash, "queue_unavailable", null);
        }
        public static IngestResult invalid(String hash, String reason) {
            return new IngestResult("INVALID", hash, reason, null);
        }
    }
}
