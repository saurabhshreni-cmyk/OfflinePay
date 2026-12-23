package com.demo.upimesh;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.model.TransactionRepository;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.DemoService;
import com.demo.upimesh.service.IdempotencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A database constraint error is a duplicate only when the packet is really in the ledger.
 * These tests use the real H2 database, so the constraint errors are real too.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:bridgeConstraint;DB_CLOSE_DELAY=-1")
class BridgeConstraintErrorTest {
    private static final int MAX_BRIDGE_NAME = 255;

    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired IdempotencyService idempotency;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    private MeshPacket packet;
    private BigDecimal aliceBefore;
    private long rowsBefore;

    @BeforeEach
    void setUp() throws Exception {
        idempotency.clear();
        packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.TEN, "1234", 5);
        aliceBefore = aliceBalance();
        rowsBefore = transactions.count();
    }

    private BigDecimal aliceBalance() {
        return accounts.findById("alice@demo").orElseThrow().getBalance();
    }

    private void failsWithReasonThenRetrySettles(String badBridge, String expectedReason) {
        var failed = bridge.ingest(packet, badBridge, 1);
        long rowsAfterFailure = transactions.count();
        int claimsAfterFailure = idempotency.size();
        var retry = bridge.ingest(packet, "phone-bridge", 1);

        assertAll(
                () -> assertEquals(rowsBefore, rowsAfterFailure, "the failed attempt writes no ledger row"),
                () -> assertEquals("INVALID", failed.outcome(), "outcome of the failed attempt"),
                () -> assertEquals(expectedReason, failed.reason(), "reason of the failed attempt"),
                () -> assertEquals(0, claimsAfterFailure, "claims still held after the failure"),
                () -> assertEquals("SETTLED", retry.outcome(), "outcome of the valid retry"),
                () -> assertEquals(rowsBefore + 1, transactions.count(), "ledger rows after the retry"),
                () -> assertEquals(aliceBefore.subtract(BigDecimal.TEN), aliceBalance(), "sender pays once"));
    }

    @Test void tooLongBridgeNameIsInvalidAndDoesNotBlockTheRetry() {
        failsWithReasonThenRetrySettles("b".repeat(MAX_BRIDGE_NAME + 1), "invalid_bridge_name");
    }

    /** A missing bridge name breaks the NOT NULL rule: a constraint error that is not a duplicate. */
    @Test void constraintErrorWithoutLedgerRowIsAnErrorAndDoesNotBlockTheRetry() {
        failsWithReasonThenRetrySettles(null, "internal_error");
    }

    @Test void longestAllowedBridgeNameSettles() {
        assertEquals("SETTLED", bridge.ingest(packet, "b".repeat(MAX_BRIDGE_NAME), 1).outcome());
    }
}
