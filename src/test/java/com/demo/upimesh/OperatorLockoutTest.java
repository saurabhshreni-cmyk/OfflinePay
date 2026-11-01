package com.demo.upimesh;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Brute-force throttling; isolated in its own context because the lockout is per client address. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:operatorLockout",
                "offlinepay.operator.password=test-only-operator-secret-1234"})
class OperatorLockoutTest {
    @Autowired TestRestTemplate http;
    @LocalServerPort int port;

    private RawHttp.Reply post(String user, String password) {
        return RawHttp.send(port, "POST", "/api/mesh/gossip", null, user, password, Map.of());
    }

    @Test void repeatedFailuresLockOutEvenTheCorrectPassword() {
        for (int i = 0; i < 5; i++) assertEquals(401, post("operator", "wrong-password-attempt-" + i).status());
        assertEquals(429, post("operator", "wrong-password-attempt-x").status());
        var locked = post("operator", "test-only-operator-secret-1234");
        assertEquals(429, locked.status());
        assertTrue(locked.headers().firstValue("Retry-After").isPresent());
        assertFalse(locked.body().contains("test-only-operator-secret"));
        assertEquals(200, http.getForEntity("/health", String.class).getStatusCode().value(),
                "health checks must never be affected by a lockout");
    }
}
