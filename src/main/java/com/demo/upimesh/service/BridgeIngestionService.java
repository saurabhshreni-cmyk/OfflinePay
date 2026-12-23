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
    private final IdempotencyService idempotency;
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

    public BridgeIngestionService(HybridCryptoService crypto, IdempotencyService idempotency,
            SettlementService settlement, DemoSenderKeys senderKeys,
            TransactionRepository transactions, SimulationJournal journal,
            @Value("${upi.mesh.packet-max-age-seconds:86400}") long maxAgeSeconds) {
        this.crypto = crypto;
        this.idempotency = idempotency;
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

    private IngestResult process(MeshPacket packet, String bridgeNodeId, int hopCount) {
        try {
            if (packet == null || packet.getCiphertext() == null || packet.getCiphertext().length() > 16384
                    || hopCount < 0 || hopCount > 64) {
                return IngestResult.invalid("?", "invalid_packet");
            }
            if (bridgeNodeId != null && bridgeNodeId.length() > MAX_BRIDGE_NAME_LENGTH) {
                return IngestResult.invalid("?", "invalid_bridge_name");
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
            if (transactions.existsByPacketHash(packetHash) || !idempotency.claim(packetHash)) {
                return IngestResult.duplicate(packetHash);
            }

            // ---- Settle ----
            Transaction tx;
            try {
                synchronized (settlementLock) {
                    tx = settlement.settle(instruction, packetHash, bridgeNodeId, hopCount);
                }
            } catch (RuntimeException failed) {
                // A constraint error is a duplicate only if this packet really is in the ledger.
                boolean alreadyInLedger = false;
                try {
                    alreadyInLedger = failed instanceof DataIntegrityViolationException
                            && transactions.existsByPacketHash(packetHash);
                } finally {
                    // Otherwise nothing was committed, so free the claim and let a redelivery retry.
                    if (!alreadyInLedger) idempotency.release(packetHash);
                }
                if (alreadyInLedger) return IngestResult.duplicate(packetHash);
                throw failed;
            }
            if (tx.getStatus() == Transaction.Status.REJECTED) {
                return new IngestResult("REJECTED", packetHash, "insufficient_funds", tx.getId());
            }
            return IngestResult.settled(packetHash, tx);

        } catch (IllegalArgumentException e) {
            return IngestResult.invalid("?", "invalid_packet");
        } catch (Exception e) {
            log.error("Ingestion error: {}", e.getMessage(), e);
            return IngestResult.invalid("?", "internal_error");
        }
    }

    public record IngestResult(String outcome, String packetHash, String reason, Long transactionId) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult("SETTLED", hash, null, tx.getId());
        }
        public static IngestResult duplicate(String hash) {
            return new IngestResult("DUPLICATE_DROPPED", hash, null, null);
        }
        public static IngestResult invalid(String hash, String reason) {
            return new IngestResult("INVALID", hash, reason, null);
        }
    }
}
