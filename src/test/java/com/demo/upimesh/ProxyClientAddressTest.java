package com.demo.upimesh;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behind a trusted edge proxy (X-Real-IP trusted, HTTPS header required): per-client lockout and rate
 * limits, spoof resistance and HTTPS enforcement. Mirrors how Railway forwards requests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:proxyClient",
                "offlinepay.operator.password=test-only-operator-secret-1234",
                "offlinepay.client-ip-header=X-Real-IP",
                "offlinepay.operator.require-forwarded-https=true",
                "offlinepay.hosted.rate-limit-per-minute=4"})
class ProxyClientAddressTest {
    private static final String GOOD = "test-only-operator-secret-1234";
    @LocalServerPort int port;
    @Autowired TestRestTemplate http;

    private RawHttp.Reply post(String path, String password, String clientIp, String proto) {
        Map<String, String> headers = new HashMap<>();
        if (clientIp != null) headers.put("X-Real-IP", clientIp);
        if (proto != null) headers.put("X-Forwarded-Proto", proto);
        return RawHttp.send(port, "POST", path, null, "operator", password, headers);
    }

    @Test void oneClientsFailuresNeverLockAnotherClient() {
        for (int i = 0; i < 5; i++) assertEquals(401, post("/api/mesh/gossip", "wrong-password-" + i, "203.0.113.10", "https").status());
        assertEquals(429, post("/api/mesh/gossip", "wrong-password-x", "203.0.113.10", "https").status());
        assertEquals(429, post("/api/mesh/gossip", GOOD, "203.0.113.10", "https").status(),
                "correct credentials from the locked address are refused");
        assertEquals(200, post("/api/mesh/gossip", GOOD, "203.0.113.20", "https").status(),
                "a different address is unaffected");
        assertEquals(200, http.getForEntity("/health", String.class).getStatusCode().value());
    }

    @Test void spoofedForwardedForAndMalformedRealIpDoNotEvadeTheLock() {
        for (int i = 0; i < 5; i++) {
            Map<String, String> h = new HashMap<>(Map.of("X-Real-IP", "198.51.100.7", "X-Forwarded-Proto", "https",
                    "X-Forwarded-For", "10.0." + i + ".1, 192.0.2." + i));
            assertEquals(401, RawHttp.send(port, "POST", "/api/mesh/gossip", null, "operator", "bad-" + i, h).status());
        }
        Map<String, String> evade = Map.of("X-Real-IP", "198.51.100.7", "X-Forwarded-Proto", "https",
                "X-Forwarded-For", "192.0.2.99");
        assertEquals(429, RawHttp.send(port, "POST", "/api/mesh/gossip", null, "operator", GOOD, evade).status());
        // An unusable header value falls back to the real peer address instead of creating a free bucket.
        assertEquals(200, post("/api/mesh/gossip", GOOD, "not-an-ip, 1.2.3.4", "https").status());
    }

    @Test void rateLimitIsPerClientAddressAndNeverAppliesToHealthOrReads() {
        for (int i = 0; i < 4; i++) assertEquals(200, post("/api/mesh/reset", GOOD, "192.0.2.50", "https").status());
        assertEquals(429, post("/api/mesh/reset", GOOD, "192.0.2.50", "https").status());
        assertEquals(200, post("/api/mesh/reset", GOOD, "192.0.2.51", "https").status());
        assertEquals(200, http.getForEntity("/health", String.class).getStatusCode().value());
        assertEquals(200, RawHttp.send(port, "GET", "/api/accounts", null, null, null,
                Map.of("X-Real-IP", "192.0.2.50")).status());
    }

    @Test void credentialsRequireTheEdgesHttpsHeader() {
        assertEquals(403, post("/api/mesh/gossip", GOOD, "192.0.2.60", "http").status());
        assertEquals(403, post("/api/mesh/gossip", GOOD, "192.0.2.60", null).status(),
                "a request that did not come through the TLS edge must not be treated as secure");
        assertEquals(200, post("/api/mesh/gossip", GOOD, "192.0.2.60", "https").status());
        assertEquals(401, RawHttp.send(port, "POST", "/api/mesh/gossip", null, null, null,
                Map.of("X-Forwarded-Proto", "http")).status(), "anonymous requests are simply unauthorized");
        assertEquals(200, RawHttp.send(port, "GET", "/health", null, null, null,
                Map.of("X-Forwarded-Proto", "http")).status(), "health is never blocked by HTTPS enforcement");
    }
}
