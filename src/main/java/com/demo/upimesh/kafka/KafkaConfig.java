package com.demo.upimesh.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.util.backoff.BackOff;

import java.util.Map;

@Configuration
@Profile("kafka")
public class KafkaConfig {
    static final int PARTITIONS = 3;
    static final int MAX_RETRIES = 6;
    private static final double DELAY_MULTIPLIER = 2;
    private static final int LONGEST_DELAY_FACTOR = 16;
    private static final String KEEP_FOREVER = "-1";
    /** Well below the dead-letter topic's 1 MB, so every packet message fits there with its extra headers. */
    private static final String LARGEST_PACKET_BYTES = "262144";

    @Bean
    NewTopic packetTopic(@Value("${offlinepay.kafka.topic}") String topic) {
        return TopicBuilder.name(topic).partitions(PARTITIONS).replicas(1)
                .config(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, LARGEST_PACKET_BYTES).build();
    }

    /** As many partitions as the packet topic, because a dead letter keeps its partition number. */
    @Bean
    NewTopic deadLetterTopic(@Value("${offlinepay.kafka.dead-letter-topic}") String topic) {
        return TopicBuilder.name(topic).partitions(PARTITIONS).replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, KEEP_FOREVER).build();
    }

    /** With a first delay of 1 s: 1, 2, 4, 8, 16, 16 s, which is 47 s in total. */
    static BackOff retryDelays(long firstDelayMillis) {
        ExponentialBackOffWithMaxRetries delays = new ExponentialBackOffWithMaxRetries(MAX_RETRIES);
        delays.setInitialInterval(firstDelayMillis);
        delays.setMultiplier(DELAY_MULTIPLIER);
        delays.setMaxInterval(firstDelayMillis * LONGEST_DELAY_FACTOR);
        return delays;
    }

    /**
     * Retry an error that may go away, then move the message to the dead-letter topic. A bad packet
     * goes there at once. The offset is committed only after the recoverer returns normally.
     */
    @Bean
    DefaultErrorHandler retryThenDeadLetter(DeadLetterRecoverer deadLetters,
            @Value("${offlinepay.kafka.first-retry-delay-ms}") long firstDelayMillis) {
        DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters, retryDelays(firstDelayMillis));
        handler.setClassifications(Map.of(BadPacketException.class, false), true); // retry everything else
        return handler;
    }
}
