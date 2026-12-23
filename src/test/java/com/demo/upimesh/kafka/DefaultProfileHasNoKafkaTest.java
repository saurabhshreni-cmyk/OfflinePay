package com.demo.upimesh.kafka;

import com.demo.upimesh.service.DirectPacketIntake;
import com.demo.upimesh.service.PacketIntake;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** Render runs the default profile, so it must hold nothing that could connect to Kafka. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:noKafka;DB_CLOSE_DELAY=-1")
class DefaultProfileHasNoKafkaTest {
    @Autowired ApplicationContext context;

    @Test void uploadsSettleDirectlyAndNoKafkaBeanExists() {
        assertInstanceOf(DirectPacketIntake.class, context.getBean(PacketIntake.class));
        assertEquals(List.of(), Arrays.stream(context.getBeanDefinitionNames())
                .filter(name -> context.getType(name) != null
                        && context.getType(name).getName().toLowerCase().contains("kafka")
                        && !context.getType(name).getName().contains("Test"))
                .toList());
    }
}
