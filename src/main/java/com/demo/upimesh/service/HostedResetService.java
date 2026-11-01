package com.demo.upimesh.service;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;

/**
 * Optional periodic reset for a shared, publicly reachable sandbox.
 *
 * Every visitor works on the same in-memory ledger, so one person's actions are visible to
 * the next. When {@code offlinepay.hosted.reset-minutes} is above zero this service restores
 * the seeded accounts, empties the ledger, replay cache, journal and mesh, and restores the
 * default node settings on that interval. It is NOT per-visitor isolation. With the default
 * of 0 nothing is ever reset automatically.
 */
@Service
public class HostedResetService {
    private static final Logger log = LoggerFactory.getLogger(HostedResetService.class);

    private final long resetMinutes;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final DemoService demo;
    private final IdempotencyService idempotency;
    private final MeshSimulatorService mesh;
    private final SimulationJournal journal;
    private final BridgeIngestionService bridge;
    private final TransactionTemplate tx;
    private volatile Instant lastReset = Instant.now();

    public HostedResetService(@Value("${offlinepay.hosted.reset-minutes:0}") long resetMinutes,
            AccountRepository accounts, TransactionRepository transactions, DemoService demo,
            IdempotencyService idempotency, MeshSimulatorService mesh, SimulationJournal journal,
            BridgeIngestionService bridge, TransactionTemplate tx) {
        this.resetMinutes = resetMinutes;
        this.accounts = accounts;
        this.transactions = transactions;
        this.demo = demo;
        this.idempotency = idempotency;
        this.mesh = mesh;
        this.journal = journal;
        this.bridge = bridge;
        this.tx = tx;
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void resetWhenDue() {
        if (resetMinutes > 0 && Duration.between(lastReset, Instant.now()).toMinutes() >= resetMinutes) {
            resetNow();
        }
    }

    /** Restore the freshly started state. Waits for any in-flight settlement to finish. */
    public void resetNow() {
        bridge.runExclusively(() -> {
            tx.executeWithoutResult(status -> {
                transactions.deleteAllInBatch();
                accounts.deleteAllInBatch();
            });
            try {
                demo.seedAccounts();
            } catch (GeneralSecurityException failure) {
                throw new IllegalStateException("Could not re-seed demo accounts", failure);
            }
            idempotency.clear();
            journal.reset();
            mesh.restoreDefaults();
            lastReset = Instant.now();
        });
        log.info("Sandbox reset to the seeded state");
    }
}
