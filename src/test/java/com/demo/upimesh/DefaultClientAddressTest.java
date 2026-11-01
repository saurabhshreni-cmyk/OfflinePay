package com.demo.upimesh;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Default configuration (no trusted proxy header): client-supplied address headers are ignored. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:defaultClient",
                "offlinepay.operator.password=test-only-operator-secret-1234"})
class DefaultClientAddressTest {
    @LocalServerPort int port;

    @Test void spoofedAddressHeadersDoNotCreateFreshBuckets() {
        // Default configuration: spoofed X-Real-IP / X-Forwarded-For must not create fresh buckets.
        for (int i = 0; i < 5; i++) {
            Map<String, String> spoof = Map.of("X-Real-IP", "198.51.100." + i, "X-Forwarded-For", "192.0.2." + i);
            assertEquals(401, RawHttp.send(port, "POST", "/api/mesh/reset", null, "operator", "bad-" + i, spoof).status());
        }
        assertEquals(429, RawHttp.send(port, "POST", "/api/mesh/reset", null, "operator", "bad-x",
                Map.of("X-Real-IP", "198.51.100.200")).status());
    }
}
