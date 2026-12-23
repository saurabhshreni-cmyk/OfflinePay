package com.demo.upimesh.controller;

import com.demo.upimesh.crypto.ServerKeyHolder;
import com.demo.upimesh.model.*;
import com.demo.upimesh.service.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Public REST surface.
 *
 * The endpoints split into three groups:
 *   /api/server-key      → so simulated senders can fetch the server's public key
 *   /api/mesh/*          → simulator endpoints (inject, gossip, flush)
 *   /api/bridge/ingest   → local simulator packet ingestion
 *   /api/accounts, /api/transactions → for the dashboard
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    @Autowired private ServerKeyHolder serverKey;
    @Autowired private DemoService demo;
    @Autowired private MeshSimulatorService mesh;
    @Autowired private PacketIntake intake;
    @Autowired private AccountRepository accountRepo;
    @Autowired private TransactionRepository txRepo;
    @Autowired private IdempotencyService idempotency;
    @Autowired private SimulationJournal journal;

    // ------------------------------------------------------------------ key

    @GetMapping("/server-key")
    public Map<String, String> getServerPublicKey() {
        return Map.of(
                "publicKey", serverKey.getPublicKeyBase64(),
                "algorithm", "RSA-2048 / OAEP-SHA256",
                "hybridScheme", "RSA-OAEP encrypts an AES-256-GCM session key"
        );
    }

    // ---------------------------------------------------------------- demo

    /**
     * Demo helper: build a packet on the server (simulating a sender phone)
     * and inject it into the mesh at the given device.
     */
    @PostMapping("/demo/send")
    public ResponseEntity<?> demoSend(@RequestBody DemoSendRequest req) throws Exception {
        MeshPacket packet = demo.createPacket(
                req.senderVpa, req.receiverVpa, req.amount, req.pin,
                req.ttl == null ? 5 : req.ttl);

        String startDevice = req.startDevice == null ? "phone-alice" : req.startDevice;
        mesh.inject(startDevice, packet);
        journal.injected(packet, req.senderVpa);

        return ResponseEntity.ok(Map.of(
                "packetId", packet.getPacketId(),
                "ciphertextPreview", packet.getCiphertext().substring(0, 64) + "...",
                "ttl", packet.getTtl(),
                "injectedAt", startDevice
        ));
    }

    public static class DemoSendRequest {
        public String senderVpa;
        public String receiverVpa;
        public BigDecimal amount;
        public String pin;
        public Integer ttl;
        public String startDevice;
    }

    // -------------------------------------------------------------- mesh sim

    @GetMapping("/mesh/state")
    public Map<String, Object> meshState() {
        List<Map<String, Object>> deviceData = new ArrayList<>();
        for (VirtualDevice d : mesh.getDevices()) {
            deviceData.add(Map.of(
                    "deviceId", d.getDeviceId(),
                    "hasInternet", d.hasInternet(),
                    "connected", d.isConnected(),
                    "packetCount", d.packetCount(),
                    "packetIds", d.getHeldPackets().stream()
                            .map(p -> p.getPacketId().substring(0, 8))
                            .toList()
            ));
        }
        var observation = mesh.lastRoundObservation();
        return Map.of(
                "devices", deviceData,
                "hasObservedRound", observation.available(),
                "lastRoundTransfers", observation.transfers(),
                "lastRoundTransferCount", observation.totalTransfers(),
                "idempotencyCacheSize", idempotency.size()
        );
    }

    @PostMapping("/mesh/gossip")
    public Map<String, Object> meshGossip() {
        MeshSimulatorService.GossipResult r = mesh.gossipOnce();
        journal.round();
        return Map.of(
                "transfers", r.transfers(),
                "deviceCounts", r.deviceCounts()
        );
    }

    /**
     * "All bridge nodes simultaneously walk outside and get 4G."
     * They all upload everything they hold to /api/bridge/ingest.
     *
     * THIS is the moment the duplicate-storm idempotency case is tested:
     * if multiple bridge nodes hold the same packet, the server gets multiple
     * concurrent POSTs of the same ciphertext, and only one should settle.
     */
    @PostMapping("/mesh/flush")
    public ResponseEntity<Map<String, Object>> meshFlush() {
        List<MeshSimulatorService.BridgeUpload> uploads = mesh.collectBridgeUploads();
        Set<String> outcomes = ConcurrentHashMap.newKeySet();

        List<Map<String, Object>> results = new ArrayList<>();
        // Upload them in parallel to actually exercise concurrent idempotency.
        uploads.parallelStream().forEach(up -> {
            // Once the queue has failed, do not make the phone wait for every other packet too.
            BridgeIngestionService.IngestResult r = outcomes.contains("QUEUE_UNAVAILABLE")
                    ? BridgeIngestionService.IngestResult.queueUnavailable("?")
                    : intake.submit(up.packet(), up.bridgeNodeId(), up.packet().getHopCount());
            outcomes.add(r.outcome());
            synchronized (results) {
                results.add(Map.of(
                        "bridgeNode", up.bridgeNodeId(),
                        "packetId", up.packet().getPacketId().substring(0, 8),
                        "outcome", r.outcome(),
                        "reason", r.reason() == null ? "" : r.reason(),
                        "transactionId", r.transactionId() == null ? -1 : r.transactionId()
                ));
            }
        });

        if (outcomes.contains("QUEUE_UNAVAILABLE")) {
            return ResponseEntity.status(503).body(Map.of(
                    "message", "The payment queue did not confirm every packet. The phones still hold them; upload again later.",
                    "uploadsAttempted", uploads.size(), "results", results));
        }
        return ResponseEntity.status(outcomes.contains("QUEUED") ? 202 : 200)
                .body(Map.of("uploadsAttempted", uploads.size(), "results", results));
    }

    @PostMapping("/mesh/reset")
    public Map<String, Object> meshReset() {
        mesh.resetMesh();
        journal.clearPending();
        return Map.of("status", "mesh packets cleared; ledger, balances and replay protection retained");
    }

    // -------------------------------------------------------------- bridge

    /**
     * Local simulator ingestion. Requires a signature from a registered demo sender;
     * this endpoint is not a production banking or authenticated human-user API.
     */
    @PostMapping("/bridge/ingest")
    public ResponseEntity<?> ingest(
            @RequestBody MeshPacket packet,
            @RequestHeader(value = "X-Bridge-Node-Id", defaultValue = "unknown") String bridgeNodeId,
            @RequestHeader(value = "X-Hop-Count", defaultValue = "0") int hopCount) {

        BridgeIngestionService.IngestResult r = intake.submit(packet, bridgeNodeId, hopCount);
        int status = switch (r.outcome()) {
            case "INVALID" -> 400;
            case "REJECTED" -> 422;
            case "QUEUED" -> 202;
            case "QUEUE_UNAVAILABLE" -> 503;
            default -> 200;
        };
        return ResponseEntity.status(status).body(r);
    }

    // ------------------------------------------------------------- accounts

    @GetMapping("/accounts")
    public List<Account> listAccounts() {
        return accountRepo.findAll();
    }

    @GetMapping("/transactions")
    public List<TransactionSummary> listTransactions() {
        return txRepo.findTop20ByOrderByIdDesc().stream().map(TransactionSummary::from).toList();
    }

    public record TransactionSummary(long id, String senderVpa, String receiverVpa,
            BigDecimal amount, Instant signedAt, Instant settledAt, String bridgeNodeId,
            int hopCount, Transaction.Status status) {
        static TransactionSummary from(Transaction tx) {
            return new TransactionSummary(tx.getId(), tx.getSenderVpa(), tx.getReceiverVpa(),
                    tx.getAmount(), tx.getSignedAt(), tx.getSettledAt(), tx.getBridgeNodeId(),
                    tx.getHopCount(), tx.getStatus());
        }
    }

    @GetMapping("/transactions/page")
    public Map<String, Object> transactionPage(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "") String account) {
        if (page < 0) throw new IllegalArgumentException("Page must be nonnegative");
        Transaction.Status selected = null;
        if (!"ALL".equals(status)) {
            try { selected = Transaction.Status.valueOf(status); }
            catch (IllegalArgumentException error) { throw new IllegalArgumentException("Invalid transaction status"); }
        }
        String query = account.trim().toLowerCase(Locale.ROOT);
        if (query.length() > 100) throw new IllegalArgumentException("Account filter is too long");
        final Transaction.Status wanted = selected;
        Specification<Transaction> filters = (root, criteria, cb) -> {
            var matches = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (wanted != null) matches.add(cb.equal(root.get("status"), wanted));
            if (!query.isEmpty()) {
                String literal = "%" + query.replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%";
                matches.add(cb.or(cb.like(cb.lower(root.get("senderVpa")), literal, '\\'),
                        cb.like(cb.lower(root.get("receiverVpa")), literal, '\\')));
            }
            return cb.and(matches.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        var paging = PageRequest.of(page, 20, Sort.by(Sort.Direction.DESC, "id"));
        var result = txRepo.findAll(filters, paging);
        int actualPage = result.getTotalPages() > 0 && page >= result.getTotalPages()
                ? result.getTotalPages() - 1 : page;
        if (actualPage != page) result = txRepo.findAll(filters,
                PageRequest.of(actualPage, 20, Sort.by(Sort.Direction.DESC, "id")));
        return Map.of("items", result.getContent().stream().map(TransactionSummary::from).toList(),
                "page", actualPage, "pageSize", 20,
                "totalItems", result.getTotalElements(), "totalPages", result.getTotalPages());
    }

    public record TransactionDetail(long id, String senderVpa, String receiverVpa,
            BigDecimal amount, Instant signedAt, Instant processedAt, Transaction.Status status,
            String bridgeNodeId, int hopCount) {
        static TransactionDetail from(Transaction tx) {
            return new TransactionDetail(tx.getId(), tx.getSenderVpa(), tx.getReceiverVpa(),
                    tx.getAmount(), tx.getSignedAt(), tx.getSettledAt(), tx.getStatus(),
                    tx.getBridgeNodeId(), tx.getHopCount());
        }
    }

    @GetMapping("/transactions/{id}")
    public ResponseEntity<?> transactionDetail(@PathVariable long id) {
        if (id <= 0) return ResponseEntity.badRequest().body(Map.of("message", "Transaction ID must be positive"));
        return txRepo.findById(id)
                .<ResponseEntity<?>>map(tx -> ResponseEntity.ok()
                        .header("Cache-Control", "no-store").body(TransactionDetail.from(tx)))
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of("message", "Transaction not found")));
    }

    @PutMapping("/mesh/nodes/{id}")
    public Map<String, Object> configureNode(@PathVariable String id, @RequestBody NodeRequest req) {
        mesh.configure(id, req.connected(), req.hasInternet());
        return meshState();
    }
    public record NodeRequest(boolean connected, boolean hasInternet) {}

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        var txs = txRepo.findAll();
        long settled = txs.stream().filter(t -> t.getStatus() == Transaction.Status.SETTLED).count();
        BigDecimal total = txs.stream().filter(t -> t.getStatus() == Transaction.Status.SETTLED)
                .map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return Map.of("transactions", txs.size(), "settled", settled,
                "rejected", txs.size() - settled, "settledValue", total,
                "activeNodes", mesh.getDevices().stream().filter(VirtualDevice::isConnected).count(),
                "offlineNodes", mesh.getDevices().stream().filter(d -> !d.isConnected()).count(),
                "journal", journal.snapshot());
    }
}
