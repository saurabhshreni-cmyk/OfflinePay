package com.demo.upimesh.kafka;

import com.demo.upimesh.model.MeshPacket;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Optional;

/** The Kafka message value. Payment details stay encrypted inside {@code ciphertext}. */
public record QueuedPacket(String packetId, String ciphertext, String signature, Long createdAt, int ttl,
        int hopCount, String bridgeNodeId, long receivedAt) {

    static QueuedPacket of(MeshPacket packet, String bridgeNodeId, int hopCount) {
        return new QueuedPacket(packet.getPacketId(), packet.getCiphertext(), packet.getSignature(),
                packet.getCreatedAt(), packet.getTtl(), hopCount, bridgeNodeId, System.currentTimeMillis());
    }

    /** Empty when the message value is missing or is not a packet. */
    static Optional<QueuedPacket> parse(ObjectMapper json, Object value) {
        if (!(value instanceof String text)) return Optional.empty();
        try {
            return Optional.ofNullable(json.readValue(text, QueuedPacket.class));
        } catch (JsonProcessingException unreadable) {
            return Optional.empty();
        }
    }

    MeshPacket toPacket() {
        MeshPacket packet = new MeshPacket();
        packet.setPacketId(packetId);
        packet.setCiphertext(ciphertext);
        packet.setSignature(signature);
        packet.setCreatedAt(createdAt);
        packet.setTtl(ttl);
        packet.setHopCount(hopCount);
        return packet;
    }
}
