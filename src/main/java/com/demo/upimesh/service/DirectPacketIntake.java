package com.demo.upimesh.service;

import com.demo.upimesh.model.MeshPacket;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** Default: settle during the upload request. */
@Service
@Profile("!kafka")
public class DirectPacketIntake implements PacketIntake {
    private final BridgeIngestionService bridge;

    public DirectPacketIntake(BridgeIngestionService bridge) { this.bridge = bridge; }

    @Override
    public BridgeIngestionService.IngestResult submit(MeshPacket packet, String bridgeNodeId, int hopCount) {
        return bridge.ingest(packet, bridgeNodeId, hopCount);
    }
}
