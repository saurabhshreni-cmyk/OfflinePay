package com.demo.upimesh.kafka;

import com.demo.upimesh.service.BridgeIngestionService;
import com.demo.upimesh.service.BridgeIngestionService.IngestResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumer. Returning normally means "done" and commits the offset; throwing means "not done",
 * so the same message is delivered again (see {@link KafkaConfig}).
 */
@Component
@Profile("kafka")
public class SettlementConsumer {
    public static final String LISTENER_ID = "settlement";
    private static final Logger log = LoggerFactory.getLogger(SettlementConsumer.class);

    private final BridgeIngestionService bridge;
    private final ObjectMapper json;

    public SettlementConsumer(BridgeIngestionService bridge, ObjectMapper json) {
        this.bridge = bridge;
        this.json = json;
    }

    @KafkaListener(id = LISTENER_ID, idIsGroup = false, topics = "${offlinepay.kafka.topic}")
    public void settle(String value) throws Exception {
        QueuedPacket message;
        try {
            message = json.readValue(value, QueuedPacket.class);
        } catch (JsonProcessingException unreadable) {
            // Trying again cannot help. The planned dead-letter topic will keep such messages.
            log.error("Skipped an unreadable message on the packet topic");
            return;
        }
        IngestResult result = bridge.ingestQueued(message.toPacket(), message.bridgeNodeId(), message.hopCount());
        log.info("Queued packet processed: {}{}", result.outcome(),
                result.reason() == null ? "" : " (" + result.reason() + ")");
    }
}
