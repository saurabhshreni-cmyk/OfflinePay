package com.demo.upimesh.kafka;

import com.demo.upimesh.crypto.HybridCryptoService;
import com.demo.upimesh.model.MeshPacket;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.BridgeIngestionService.IngestResult;
import com.demo.upimesh.service.PacketIntake;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * Producer. Stores an uploaded packet in Kafka and says QUEUED only after the broker confirms it.
 * Signature, age and duplicates are checked later by the consumer.
 */
@Service
@Profile("kafka")
public class KafkaPacketIntake implements PacketIntake {
    private static final Logger log = LoggerFactory.getLogger(KafkaPacketIntake.class);
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;
    /** Far below Kafka's 1 MB limit, so a dead letter with its extra headers always fits too. */
    private static final int MAX_MESSAGE_CHARS = 65_536;

    private final BridgeIngestionService bridge;
    private final HybridCryptoService crypto;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final String topic;

    public KafkaPacketIntake(BridgeIngestionService bridge, HybridCryptoService crypto,
            KafkaTemplate<String, String> kafka, ObjectMapper json,
            @Value("${offlinepay.kafka.topic}") String topic) {
        this.bridge = bridge;
        this.crypto = crypto;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    @Override
    public IngestResult submit(MeshPacket packet, String bridgeNodeId, int hopCount) {
        // The direct path rejects malformed uploads and records them in the delivery history.
        if (BridgeIngestionService.isMalformed(packet, bridgeNodeId, hopCount)) {
            return bridge.ingest(packet, bridgeNodeId, hopCount);
        }
        String packetHash;
        try {
            packetHash = crypto.hashCiphertext(packet.getCiphertext());
        } catch (Exception notBase64) {
            return bridge.ingest(packet, bridgeNodeId, hopCount);
        }
        return store(packetHash, QueuedPacket.of(packet, bridgeNodeId, hopCount));
    }

    private IngestResult store(String packetHash, QueuedPacket message) {
        try {
            String value = json.writeValueAsString(message);
            if (value.length() > MAX_MESSAGE_CHARS) return IngestResult.invalid(packetHash, "invalid_packet");
            // Same packet, same key, same partition: copies are settled one after another.
            kafka.send(topic, packetHash, value)
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return IngestResult.queued(packetHash);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return IngestResult.queueUnavailable(packetHash);
        } catch (JsonProcessingException unreadable) {
            return IngestResult.invalid(packetHash, "invalid_packet");
        } catch (Exception failed) {
            Throwable cause = NestedExceptionUtils.getMostSpecificCause(failed);
            log.warn("Kafka did not confirm packet {}: {}", packetHash.substring(0, 12) + "...", cause.toString());
            return IngestResult.queueUnavailable(packetHash);
        }
    }
}
