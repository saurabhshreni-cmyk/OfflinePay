package com.demo.upimesh.redis;

import com.demo.upimesh.model.Transaction;
import com.demo.upimesh.model.TransactionRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/** What happened to a queued packet. Operator only on a protected copy, like every other new /api path. */
@RestController
@Profile("kafka")
public class PacketStatusController {
    private static final Set<String> NOT_IN_LEDGER = Set.of("INVALID", "FAILED");

    private final TransactionRepository transactions;
    private final PacketOutcomes outcomes;

    public PacketStatusController(TransactionRepository transactions, PacketOutcomes outcomes) {
        this.transactions = transactions;
        this.outcomes = outcomes;
    }

    @GetMapping("/api/bridge/status/{packetHash}")
    public ResponseEntity<Map<String, String>> status(@PathVariable String packetHash) {
        if (!PacketOutcomes.isPacketHash(packetHash)) {
            return ResponseEntity.badRequest().body(Map.of("message", "Not a packet hash"));
        }
        // The ledger first. Only it can say SETTLED or REJECTED: after a reset Redis may still hold an old one.
        String outcome = transactions.findByPacketHash(packetHash).map(Transaction::getStatus).map(Enum::name)
                .or(() -> outcomes.find(packetHash).filter(NOT_IN_LEDGER::contains)).orElse("PENDING");
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("packetHash", packetHash, "outcome", outcome));
    }
}
