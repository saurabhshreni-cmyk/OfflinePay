package com.demo.upimesh.service;

import com.demo.upimesh.model.MeshPacket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simulates the Bluetooth mesh.
 *
 * Each VirtualDevice represents a phone. The "gossip" step picks pairs of
 * devices that are nearby (we just say all devices are nearby for the demo)
 * and copies packets between them, decrementing TTL each hop.
 *
 * When a device with internet (a "bridge node") holds a packet, the demo's
 * /api/mesh/flush endpoint causes it to actually POST that packet to our
 * backend — simulating the moment a phone walks outside and gets 4G.
 */
@Service
public class MeshSimulatorService {

    private static final Logger log = LoggerFactory.getLogger(MeshSimulatorService.class);

    private final Map<String, VirtualDevice> devices = new ConcurrentHashMap<>();
    private List<ObservedTransfer> lastRoundTransfers = null;
    private int lastRoundTransferCount;

    public MeshSimulatorService() {
        // Default scenario: 4 offline phones in a basement, 1 phone outside with 4G
        seedDefaultDevices();
    }

    private void seedDefaultDevices() {
        devices.put("phone-alice",   new VirtualDevice("phone-alice",   false));
        devices.put("phone-stranger1", new VirtualDevice("phone-stranger1", false));
        devices.put("phone-stranger2", new VirtualDevice("phone-stranger2", false));
        devices.put("phone-stranger3", new VirtualDevice("phone-stranger3", false));
        devices.put("phone-bridge",  new VirtualDevice("phone-bridge",  true));
    }

    public Collection<VirtualDevice> getDevices() {
        return devices.values().stream().sorted(Comparator.comparing(VirtualDevice::getDeviceId)).toList();
    }

    public VirtualDevice getDevice(String id) {
        return devices.get(id);
    }

    /**
     * Sender drops a packet into the mesh by handing it to their own device.
     */
    public synchronized void inject(String senderDeviceId, MeshPacket packet) {
        VirtualDevice sender = devices.get(senderDeviceId);
        if (sender == null) throw new IllegalArgumentException("Unknown device: " + senderDeviceId);
        if (!sender.isConnected()) throw new IllegalArgumentException("Sender device disconnected");
        sender.hold(packet);
        log.info("Packet {} injected at {} (TTL={})",
                packet.getPacketId().substring(0, 8), senderDeviceId, packet.getTtl());
    }

    /**
     * One round of gossip. Every device shares everything it has with every
     * other device. TTL is decremented per hop; packets at TTL 0 stay where
     * they are but are not forwarded further.
     *
     * Real BLE gossip would be pair-by-pair when devices come into range.
     * For the demo we let everyone gossip with everyone in one round, which
     * is equivalent to "fast-forward N rounds of pairwise gossip".
     */
    public synchronized GossipResult gossipOnce() {
        int transfers = 0;
        List<ObservedTransfer> observed = new ArrayList<>();
        List<VirtualDevice> deviceList = new ArrayList<>(getDevices());

        // Snapshot what each device holds at the start of this round, so
        // we don't gossip the same packet through 5 devices in 1 step.
        Map<String, List<MeshPacket>> snapshot = new HashMap<>();
        for (VirtualDevice d : deviceList) {
            snapshot.put(d.getDeviceId(), new ArrayList<>(d.getHeldPackets()));
        }

        for (VirtualDevice src : deviceList) {
            if (!src.isConnected()) continue;
            for (MeshPacket pkt : snapshot.get(src.getDeviceId())) {
                if (pkt.getTtl() <= 0) continue;
                for (VirtualDevice dst : deviceList) {
                    if (dst == src) continue;
                    if (!dst.isConnected()) continue;
                    if (dst.holds(pkt.getPacketId())) continue;
                    MeshPacket copy = new MeshPacket();
                    copy.setPacketId(pkt.getPacketId());
                    copy.setTtl(pkt.getTtl() - 1);
                    copy.setCreatedAt(pkt.getCreatedAt());
                    copy.setCiphertext(pkt.getCiphertext());
                    copy.setSignature(pkt.getSignature());
                    copy.setHopCount(pkt.getHopCount() + 1);
                    dst.hold(copy);
                    transfers++;
                    if (observed.size() < 100) observed.add(new ObservedTransfer(
                            src.getDeviceId(), dst.getDeviceId(), pkt.getPacketId().substring(0, 8)));
                }
            }
        }

        lastRoundTransfers = List.copyOf(observed);
        lastRoundTransferCount = transfers;
        log.info("Gossip round complete: {} packet transfers", transfers);
        return new GossipResult(transfers, snapshotMap());
    }

    public Map<String, Integer> snapshotMap() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (VirtualDevice d : devices.values()) {
            m.put(d.getDeviceId(), d.packetCount());
        }
        return m;
    }

    /**
     * Returns all packets held by devices with internet — these are what would
     * be uploaded to the backend the moment they reach connectivity.
     */
    public synchronized List<BridgeUpload> collectBridgeUploads() {
        List<BridgeUpload> out = new ArrayList<>();
        for (VirtualDevice d : devices.values()) {
            if (!d.hasInternet() || !d.isConnected()) continue;
            for (MeshPacket pkt : d.getHeldPackets()) {
                out.add(new BridgeUpload(d.getDeviceId(), pkt));
            }
        }
        return out;
    }

    public synchronized void resetMesh() {
        devices.values().forEach(VirtualDevice::clear);
        lastRoundTransfers = null;
        lastRoundTransferCount = 0;
    }

    /** Rebuild the five default phones (clears packets and node settings). */
    public synchronized void restoreDefaults() {
        devices.clear();
        seedDefaultDevices();
        lastRoundTransfers = null;
        lastRoundTransferCount = 0;
    }

    public synchronized void configure(String id, boolean connected, boolean internet) {
        VirtualDevice device = devices.get(id);
        if (device == null) throw new IllegalArgumentException("Unknown device");
        device.setConnected(connected);
        device.setHasInternet(internet);
    }

    public record GossipResult(int transfers, Map<String, Integer> deviceCounts) {}
    public record ObservedTransfer(String from, String to, String packetId) {}
    public record RoundObservation(boolean available, List<ObservedTransfer> transfers, int totalTransfers) {}
    public synchronized RoundObservation lastRoundObservation() {
        return new RoundObservation(lastRoundTransfers != null,
                lastRoundTransfers == null ? List.of() : lastRoundTransfers, lastRoundTransferCount);
    }
    public record BridgeUpload(String bridgeNodeId, MeshPacket packet) {}
}
