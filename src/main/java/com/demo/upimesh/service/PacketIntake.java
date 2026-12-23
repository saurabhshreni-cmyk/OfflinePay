package com.demo.upimesh.service;

import com.demo.upimesh.model.MeshPacket;

/** Where an uploaded packet goes first: straight to settlement, or into a queue. */
public interface PacketIntake {
    BridgeIngestionService.IngestResult submit(MeshPacket packet, String bridgeNodeId, int hopCount);
}
