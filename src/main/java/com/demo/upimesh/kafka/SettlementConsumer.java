package com.demo.upimesh.kafka;

import com.demo.upimesh.redis.PacketOutcomes;
import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.BridgeIngestionService.IngestResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumer. Returning normally means "done" and commits the offset. Throwing means "not done":
 * the message is retried or moved to the dead-letter topic (see {@link KafkaConfig}).
 */
@Component
@Profile("kafka")
public class SettlementConsumer {
    public static final String LISTENER_ID = "settlement";
    private static final Logger log = LoggerFactory.getLogger(SettlementConsumer.class);

    private final BridgeIngestionService bridge;
    private final PacketOutcomes outcomes;
    private final ObjectMapper json;

    public SettlementConsumer(BridgeIngestionService bridge, PacketOutcomes outcomes, ObjectMapper json) {
        this.bridge = bridge;
        this.outcomes = outcomes;
        this.json = json;
    }

    @KafkaListener(id = LISTENER_ID, idIsGroup = false, topics = "${offlinepay.kafka.topic}")
    public void settle(ConsumerRecord<String, String> record) throws Exception {
        QueuedPacket message = QueuedPacket.parse(json, record.value())
                .orElseThrow(() -> new BadPacketException("unreadable_message"));
        IngestResult result = settle(message);
        if ("INVALID".equals(result.outcome())) throw new BadPacketException(result.reason());
        if (!"DUPLICATE_DROPPED".equals(result.outcome())) outcomes.save(record.key(), result.outcome());
        log.info("Queued packet processed: {}", result.outcome());
    }

    private IngestResult settle(QueuedPacket message) throws Exception {
        try {
            return bridge.ingestQueued(message.toPacket(), message.bridgeNodeId(), message.hopCount());
        } catch (Error error) {
            // Spring stops the consumer on an Error. As an exception it is retried like any other failure.
            throw new IllegalStateException("Settlement stopped with an error", error);
        }
    }
}
