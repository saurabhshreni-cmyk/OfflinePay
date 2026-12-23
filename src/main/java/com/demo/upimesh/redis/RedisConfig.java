package com.demo.upimesh.redis;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

@Configuration
@Profile("kafka")
public class RedisConfig {
    /**
     * Connect once before the Kafka consumer starts. Otherwise the first messages arrive on several
     * threads while one of them is still connecting, and the others would go on without Redis.
     */
    @Bean
    InitializingBean connectToRedisFirst(RedisCalls calls, StringRedisTemplate redis) {
        return () -> calls.orElse(() -> redis.hasKey("offlinepay:startup"), () -> false);
    }

    /** While the connection is lost, fail at once. The default is to queue commands until they time out. */
    @Bean
    LettuceClientConfigurationBuilderCustomizer failFastWhenDisconnected(
            @Value("${spring.data.redis.connect-timeout}") Duration connectTimeout) {
        return client -> client.clientOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
                .timeoutOptions(TimeoutOptions.enabled())
                .build());
    }
}
