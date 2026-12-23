package com.demo.upimesh.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.Map;

@Configuration
@Profile("kafka")
public class KafkaConfig {
    static final int PARTITIONS = 3;
    private static final long REDELIVERY_DELAY_MILLIS = 1000;

    @Bean
    NewTopic packetTopic(@Value("${offlinepay.kafka.topic}") String topic) {
        return TopicBuilder.name(topic).partitions(PARTITIONS).replicas(1).build();
    }

    /**
     * Deliver a failed message again, without a limit. Spring's default gives up after ten tries and
     * commits the offset, which would lose the payment. The cost is that one message that always fails
     * blocks its partition; limited retries and a dead-letter topic are the next planned step.
     */
    @Bean
    DefaultErrorHandler redeliverUntilSettled() {
        DefaultErrorHandler handler = new DefaultErrorHandler(
                new FixedBackOff(REDELIVERY_DELAY_MILLIS, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.setClassifications(Map.of(), true); // no exception type is skipped
        return handler;
    }
}
