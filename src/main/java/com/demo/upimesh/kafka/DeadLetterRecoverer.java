package com.demo.upimesh.kafka;

import com.demo.upimesh.redis.PacketOutcomes;
import com.demo.upimesh.service.BridgeIngestionService.IngestResult;
import com.demo.upimesh.service.SimulationJournal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Moves a message that cannot be settled to the dead-letter topic, unchanged, with a short reason.
 * If Kafka does not confirm the copy this throws, so the original offset is not committed and the
 * message is delivered again.
 */
@Component
@Profile("kafka")
public class DeadLetterRecoverer implements ConsumerRecordRecoverer {
    static final String REASON_HEADER = "offlinepay-reason";
    static final String ORIGIN_HEADER = "offlinepay-origin";
    static final String RETRIES_USED_UP = "settlement_failed";
    private static final Logger log = LoggerFactory.getLogger(DeadLetterRecoverer.class);
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;
    private static final long PAUSE_AFTER_FAILURE_MILLIS = 1000;

    private final KafkaTemplate<Object, Object> kafka;
    private final SimulationJournal journal;
    private final PacketOutcomes outcomes;
    private final ObjectMapper json;
    private final String deadLetterTopic;

    public DeadLetterRecoverer(KafkaTemplate<Object, Object> kafka, SimulationJournal journal,
            PacketOutcomes outcomes, ObjectMapper json,
            @Value("${offlinepay.kafka.dead-letter-topic}") String deadLetterTopic) {
        this.kafka = kafka;
        this.journal = journal;
        this.outcomes = outcomes;
        this.json = json;
        this.deadLetterTopic = deadLetterTopic;
    }

    @Override
    public void accept(ConsumerRecord<?, ?> failed, Exception error) {
        BadPacketException bad = findBadPacket(error);
        String reason = bad == null ? RETRIES_USED_UP : bad.reason();
        String origin = failed.topic() + "-" + failed.partition() + "@" + failed.offset();

        // The exception text is not copied: it can name accounts or amounts.
        ProducerRecord<Object, Object> copy = new ProducerRecord<>(deadLetterTopic, failed.partition(),
                failed.key(), failed.value());
        copy.headers().add(REASON_HEADER, reason.getBytes(StandardCharsets.UTF_8));
        copy.headers().add(ORIGIN_HEADER, origin.getBytes(StandardCharsets.UTF_8));
        publish(copy, origin);

        log.warn("Moved {} to {}: {}", origin, deadLetterTopic, reason);
        String outcome = bad == null ? "FAILED" : "INVALID";
        outcomes.save(failed.key(), outcome);
        recordOutcome(failed.value(), outcome, reason);
    }

    private void publish(ProducerRecord<Object, Object> copy, String origin) {
        try {
            kafka.send(copy).get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new KafkaException("Interrupted while moving " + origin + " to the dead-letter topic", interrupted);
        } catch (Exception notConfirmed) {
            pause();
            throw new KafkaException("Kafka did not confirm the dead letter for " + origin, notConfirmed);
        }
    }

    /** The message is delivered again at once, so do not spin while the topic refuses it. */
    private static void pause() {
        try {
            Thread.sleep(PAUSE_AFTER_FAILURE_MILLIS);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        }
    }

    private void recordOutcome(Object value, String outcome, String reason) {
        IngestResult result = new IngestResult(outcome, "?", reason, null);
        QueuedPacket message = QueuedPacket.parse(json, value).orElse(null);
        if (message == null) journal.record(null, result, null, 0);
        else journal.record(message.toPacket(), result, message.bridgeNodeId(), message.hopCount());
    }

    private static BadPacketException findBadPacket(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof BadPacketException bad) return bad;
        }
        return null;
    }
}
