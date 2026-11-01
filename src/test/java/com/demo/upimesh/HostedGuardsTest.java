package com.demo.upimesh;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Readiness probe, request-size cap and the opt-in rate limit (3 mutating calls per minute here). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:hostedGuards",
                "offlinepay.hosted.rate-limit-per-minute=3"})
class HostedGuardsTest {
    @Autowired TestRestTemplate http;

    @Test void healthReportsComponentsWithoutSensitiveDetail() {
        var response = http.getForEntity("/health", Map.class);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("UP", response.getBody().get("status"));
        assertEquals("UP", response.getBody().get("database"));
        assertEquals("available", response.getBody().get("riskModel"));
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(3, response.getBody().size(), "health must expose only coarse status fields");
    }

    @Test void oversizedApiBodyIsRejectedBeforeProcessing() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"senderVpa\":\"" + "a".repeat(70_000) + "\"}";
        var response = http.postForEntity("/api/demo/send", new HttpEntity<>(body, headers), Map.class);
        assertEquals(413, response.getStatusCode().value());
        assertEquals("payload_too_large", response.getBody().get("error"));
    }

    @Test void mutatingCallsAreRateLimitedButReadsAreNot() {
        for (int i = 0; i < 3; i++) {
            assertEquals(200, http.postForEntity("/api/mesh/reset", null, Map.class)
                    .getStatusCode().value(), "call " + (i + 1) + " is within the limit");
        }
        var limited = http.postForEntity("/api/mesh/reset", null, Map.class);
        assertEquals(429, limited.getStatusCode().value());
        assertEquals("rate_limited", limited.getBody().get("error"));
        assertNotNull(limited.getHeaders().getFirst("Retry-After"));

        for (int i = 0; i < 10; i++) {
            assertEquals(200, http.getForEntity("/api/accounts", String.class).getStatusCode().value());
        }
        assertTrue(http.getForEntity("/health", Map.class).getStatusCode().is2xxSuccessful());
        assertFalse(limited.getBody().containsKey("stack"));
    }
}
