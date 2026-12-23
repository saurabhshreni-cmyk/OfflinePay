package com.demo.upimesh;

import com.demo.upimesh.crypto.DemoSenderKeys;
import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.PaymentInstruction;
import com.demo.upimesh.model.Transaction;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.IdempotencyService;
import com.demo.upimesh.service.SettlementService;
import com.demo.upimesh.service.SimulationJournal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Failure policy after a packet has authenticated and claimed its idempotency key:
 * a settlement that does not commit must free the claim so redelivery can succeed, while a
 * unique-index collision means the packet is already in the ledger and is a duplicate.
 */
class BridgeIngestionFailurePolicyTest {
    private static final String HASH = "hash-under-test";

    private final HybridCryptoService crypto = mock(HybridCryptoService.class);
    private final SettlementService settlement = mock(SettlementService.class);
    private final DemoSenderKeys senderKeys = mock(DemoSenderKeys.class);
    private final TransactionRepository transactions = mock(TransactionRepository.class);
    private final IdempotencyService idempotency = new IdempotencyService();
    private BridgeIngestionService service;
    private MeshPacket packet;

    @BeforeEach
    void setUp() throws Exception {
        service = new BridgeIngestionService(crypto, idempotency, settlement, senderKeys,
                transactions, mock(SimulationJournal.class), 86400L);
        packet = new MeshPacket();
        packet.setCiphertext("ciphertext");
        packet.setSignature("signature");
        when(crypto.hashCiphertext(anyString())).thenReturn(HASH);
        when(crypto.decrypt(anyString())).thenReturn(new PaymentInstruction("alice@demo",
                "bob@demo", BigDecimal.TEN, "pin", "nonce", System.currentTimeMillis()));
        when(senderKeys.verify(anyString(), anyString(), anyString())).thenReturn(true);
    }

    private Transaction settled() {
        Transaction tx = mock(Transaction.class);
        when(tx.getStatus()).thenReturn(Transaction.Status.SETTLED);
        when(tx.getId()).thenReturn(7L);
        return tx;
    }

    @Test void failedSettlementReleasesTheClaimSoRedeliverySettles() {
        when(settlement.settle(any(), anyString(), anyString(), anyInt()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Object.class, "alice@demo"))
                .thenReturn(settled());

        var first = service.ingest(packet, "bridge", 1);
        assertEquals("INVALID", first.outcome());
        assertEquals("internal_error", first.reason());
        assertEquals(0, idempotency.size(), "a failed settlement must not keep its claim");

        var second = service.ingest(packet, "bridge", 1);
        assertEquals("SETTLED", second.outcome());
        verify(settlement, times(2)).settle(any(), anyString(), anyString(), anyInt());
    }

    @Test void uniqueHashCollisionIsReportedAsDuplicateAndKeepsTheClaim() {
        // Not in the ledger at the first check, but there once the unique index has fired.
        when(transactions.existsByPacketHash(HASH)).thenReturn(false, true);
        when(settlement.settle(any(), anyString(), anyString(), anyInt()))
                .thenThrow(new DataIntegrityViolationException("unique packet_hash"));

        var result = service.ingest(packet, "bridge", 1);

        assertEquals("DUPLICATE_DROPPED", result.outcome());
        assertEquals(1, idempotency.size());
        assertEquals("DUPLICATE_DROPPED", service.ingest(packet, "bridge", 1).outcome());
        verify(settlement, times(1)).settle(any(), anyString(), anyString(), anyInt());
    }

    @Test void failedLedgerCheckAfterConstraintErrorStillReleasesTheClaim() {
        when(settlement.settle(any(), anyString(), anyString(), anyInt()))
                .thenThrow(new DataIntegrityViolationException("some constraint"));
        when(transactions.existsByPacketHash(HASH)).thenReturn(false)
                .thenThrow(new DataAccessResourceFailureException("database down"));

        var result = service.ingest(packet, "bridge", 1);

        assertEquals("INVALID", result.outcome());
        assertEquals("internal_error", result.reason());
        assertEquals(0, idempotency.size(), "a failed settlement must not keep its claim");
    }
}
