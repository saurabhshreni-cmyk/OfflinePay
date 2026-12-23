import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Prints the dead-letter topic of the local "kafka" profile. Read only: it joins no consumer group,
 * commits nothing and sends nothing. See docs/KAFKA_REDIS_DESIGN.md for the command.
 */
public class ReadDeadLetters {
    private static final String TOPIC = "offlinepay.packets.dlt";

    public static void main(String[] args) {
        String broker = args.length > 0 ? args[0] : "localhost:9092";
        try (var reader = new KafkaConsumer<>(Map.<String, Object>of("bootstrap.servers", broker,
                "default.api.timeout.ms", 5000, "allow.auto.create.topics", false),
                new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = reader.partitionsFor(TOPIC).stream()
                    .map(p -> new TopicPartition(TOPIC, p.partition())).toList();
            reader.assign(partitions);
            reader.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = reader.endOffsets(partitions);
            int count = 0;
            while (partitions.stream().anyMatch(p -> reader.position(p) < ends.get(p))) {
                for (ConsumerRecord<String, String> dead : reader.poll(Duration.ofMillis(500))) {
                    count++;
                    System.out.printf("%s  reason=%s  from=%s%n  key=%s%n  message=%s%n",
                            Instant.ofEpochMilli(dead.timestamp()), header(dead, "offlinepay-reason"),
                            header(dead, "offlinepay-origin"), dead.key(), dead.value());
                }
            }
            System.out.println(count + " dead letter(s)");
        }
    }

    private static String header(ConsumerRecord<String, String> dead, String name) {
        Header header = dead.headers().lastHeader(name);
        return header == null ? "?" : new String(header.value(), StandardCharsets.UTF_8);
    }
}
