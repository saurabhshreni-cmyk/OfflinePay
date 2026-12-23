package com.demo.upimesh.service;

import com.demo.upimesh.model.MeshPacket;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;

/** Bounded local attempt history; counters cover this JVM session, not real payments. */
@Service
public class SimulationJournal {
    private final Deque<Map<String, Object>> events = new ArrayDeque<>();
    private final Map<String, Long> outcomes = new LinkedHashMap<>();
    private final Set<String> pending = new HashSet<>();
    private final Map<String, Deque<Long>> senderTimes = new HashMap<>();
    private long injected;
    private long rounds;

    public synchronized void injected(MeshPacket packet, String sender) {
        pending.add(packet.getPacketId());
        injected++;
        senderTimes.computeIfAbsent(sender, k -> new ArrayDeque<>()).addLast(System.currentTimeMillis());
        recentCount(sender);
    }
    public synchronized int recentCount(String sender) {
        var times = senderTimes.computeIfAbsent(sender, k -> new ArrayDeque<>());
        long cutoff = System.currentTimeMillis() - 60000;
        while (!times.isEmpty() && times.peekFirst() < cutoff) times.removeFirst();
        return times.size();
    }
    public synchronized void round() { rounds++; }
    /** Forget all session history; used when the hosted sandbox is reset. */
    public synchronized void reset() {
        events.clear(); outcomes.clear(); pending.clear(); senderTimes.clear();
        injected = 0; rounds = 0;
    }
    public synchronized void clearPending() { pending.clear(); }
    public synchronized void record(MeshPacket packet, BridgeIngestionService.IngestResult result, String bridge, int hops) {
        outcomes.merge(result.outcome(), 1L, Long::sum);
        String id = packet == null || packet.getPacketId() == null ? "unknown" : packet.getPacketId();
        // After INVALID or FAILED nothing was settled, so the payment still awaits a valid delivery.
        if (!Set.of("INVALID", "FAILED").contains(result.outcome())) pending.remove(id);
        events.addFirst(Map.of("time", Instant.now().toString(), "packetId", id,
                "outcome", result.outcome(), "reason", result.reason() == null ? "" : result.reason(),
                "bridge", bridge == null ? "unknown" : bridge, "hops", hops));
        while (events.size() > 100) events.removeLast();
    }
    public synchronized Map<String, Object> snapshot() {
        return Map.of("injected", injected, "pending", pending.size(), "rounds", rounds,
                "attempts", Map.copyOf(outcomes), "events", List.copyOf(events));
    }
}
