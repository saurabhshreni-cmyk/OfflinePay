package com.demo.upimesh.kafka;

import org.junit.jupiter.api.Test;
import org.springframework.util.backoff.BackOffExecution;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The delays in the real settings file, without waiting for them. */
class KafkaRetryDelaysTest {
    @Test void realSettingsRetryFor47SecondsAndThenStop() throws IOException {
        Properties settings = new Properties();
        try (var input = getClass().getResourceAsStream("/application-kafka.properties")) { settings.load(input); }
        BackOffExecution delays = KafkaConfig.retryDelays(
                Long.parseLong(settings.getProperty("offlinepay.kafka.first-retry-delay-ms"))).start();

        List<Long> seconds = new ArrayList<>();
        for (long d = delays.nextBackOff(); d != BackOffExecution.STOP; d = delays.nextBackOff()) seconds.add(d / 1000);

        assertEquals(List.of(1L, 2L, 4L, 8L, 16L, 16L), seconds);
        assertEquals(47, seconds.stream().mapToLong(Long::longValue).sum());
    }
}
