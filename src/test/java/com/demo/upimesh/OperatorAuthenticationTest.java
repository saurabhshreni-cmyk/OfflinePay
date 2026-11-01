package com.demo.upimesh;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.model.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Hosted-mode access policy: public reads, operator-only mutations, lockout, no secret leakage. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:operatorAuth",
                "offlinepay.operator.password=test-only-operator-secret-1234"})
class OperatorAuthenticationTest {
    private static final String SECRET = "test-only-operator-secret-1234";
    private static final String SEND = "{\"senderVpa\":\"alice@demo\",\"receiverVpa\":\"bob@demo\","
            + "\"amount\":10,\"pin\":\"1234\",\"ttl\":5,\"startDevice\":\"phone-alice\"}";

    @Autowired TestRestTemplate http;
    @Autowired AccountRepository accounts;
    @Autowired TransactionRepository transactions;

    @LocalServerPort int port;

    private record Creds(String user, String password, Map<String, String> extra) {}

    private Creds json(String user, String password) { return new Creds(user, password, new java.util.HashMap<>()); }

    private RawHttp.Reply call(HttpMethod method, String path, String body, Creds c) {
        return RawHttp.send(port, method.name(), path, body, c.user(), c.password(), c.extra());
    }

    private String balances() {
        return accounts.findAll().stream().sorted((a, b) -> a.getVpa().compareTo(b.getVpa()))
                .map(a -> a.getVpa() + "=" + a.getBalance().toPlainString())
                .collect(Collectors.joining(","));
    }

    @Test void anonymousMutationsAreRejectedAndChangeNothing() {
        String before = balances() + "|" + transactions.count();
        List<Object[]> attempts = List.of(
                new Object[]{HttpMethod.POST, "/api/demo/send", SEND},
                new Object[]{HttpMethod.POST, "/api/mesh/gossip", null},
                new Object[]{HttpMethod.POST, "/api/mesh/flush", null},
                new Object[]{HttpMethod.POST, "/api/mesh/reset", null},
                new Object[]{HttpMethod.PUT, "/api/mesh/nodes/phone-alice", "{\"connected\":false,\"hasInternet\":false}"},
                new Object[]{HttpMethod.POST, "/api/bridge/ingest", "{}"},
                new Object[]{HttpMethod.DELETE, "/api/accounts", null},
                new Object[]{HttpMethod.GET, "/api/auth/session", null});
        for (Object[] a : attempts) {
            var response = call((HttpMethod) a[0], (String) a[1], (String) a[2], json(null, null));
            assertEquals(401, response.status(), a[0] + " " + a[1]);
            assertNull(response.headers().firstValue("WWW-Authenticate").orElse(null),
                    "no browser Basic prompt may be triggered");
            assertFalse(response.body().contains("Exception"));
        }
        assertEquals(before, balances() + "|" + transactions.count());
    }

    @Test void incorrectCredentialsAreRejected() {
        var wrongPassword = call(HttpMethod.POST, "/api/mesh/gossip", null, json("operator", "not-the-password-xx"));
        assertEquals(401, wrongPassword.status());
        var wrongUser = call(HttpMethod.POST, "/api/mesh/gossip", null, json("admin", SECRET));
        assertEquals(401, wrongUser.status());
        assertFalse(wrongPassword.body().contains(SECRET));
    }

    @Test void authorizedOperatorCanOperateTheSimulator() {
        var session = call(HttpMethod.GET, "/api/auth/session", null, json("operator", SECRET));
        assertEquals(200, session.status());
        var send = call(HttpMethod.POST, "/api/demo/send", SEND, json("operator", SECRET));
        assertEquals(200, send.status());
        assertTrue(send.body().contains("packetId"));
        assertEquals(200, call(HttpMethod.POST, "/api/mesh/gossip", null, json("operator", SECRET)).status());
        assertEquals(200, call(HttpMethod.PUT, "/api/mesh/nodes/phone-alice",
                "{\"connected\":true,\"hasInternet\":false}", json("operator", SECRET)).status());
        assertEquals(200, call(HttpMethod.POST, "/api/mesh/reset", null, json("operator", SECRET)).status());
    }

    @Test void readOnlyEndpointsAndHealthStayPublic() {
        for (String path : List.of("/", "/dashboard.js", "/health", "/api/accounts", "/api/transactions",
                "/api/transactions/page?page=0", "/api/mesh/state", "/api/dashboard", "/api/server-key",
                "/api/auth/status")) {
            assertEquals(200, http.getForEntity(path, String.class).getStatusCode().value(), path);
        }
        var preview = call(HttpMethod.POST, "/api/risk/preview",
                "{\"senderVpa\":\"alice@demo\",\"receiverVpa\":\"bob@demo\",\"amount\":10}", json(null, null));
        assertEquals(200, preview.status(), "advisory preview is read-only");
        var status = http.getForEntity("/api/auth/status", Map.class);
        assertEquals(Boolean.TRUE, status.getBody().get("authRequired"));
    }

    @Test void unknownPathsAndNonApiWritesAreNotOpen() {
        assertEquals(401, call(HttpMethod.POST, "/", "{}", json(null, null)).status());
        assertEquals(401, call(HttpMethod.GET, "/api/unknown", null, json(null, null)).status());
        assertTrue(http.getForEntity("/h2-console", String.class).getStatusCode().isError());
        assertTrue(http.getForEntity("/actuator/env", String.class).getStatusCode().isError());
    }

    @Test void secretNeverAppearsInPublicResponses() {
        StringBuilder everything = new StringBuilder();
        for (String path : List.of("/", "/dashboard.js", "/health", "/api/accounts", "/api/transactions",
                "/api/mesh/state", "/api/dashboard", "/api/server-key", "/api/auth/status")) {
            var response = http.getForEntity(path, String.class);
            everything.append(response.getBody()).append(response.getHeaders());
        }
        assertFalse(everything.toString().contains(SECRET));
        assertFalse(everything.toString().toLowerCase().contains("operator_password"));
    }

    @Test void securityHeadersAreSet() {
        var headers = http.getForEntity("/", String.class).getHeaders();
        assertEquals("nosniff", headers.getFirst("X-Content-Type-Options"));
        assertEquals("DENY", headers.getFirst("X-Frame-Options"));
    }

    @Test void authorizedMalformedInputIsAClientErrorWithoutInternals() {
        var broken = call(HttpMethod.POST, "/api/demo/send", "{not json", json("operator", SECRET));
        assertEquals(400, broken.status());
        var empty = call(HttpMethod.POST, "/api/demo/send", "{}", json("operator", SECRET));
        assertEquals(400, empty.status());
        assertFalse(empty.body().contains("at com.demo"));
    }

    @Test void httpsOnlyProxyHeaderBlocksCredentialsOverPlainHttp() {
        Creds headers = json("operator", SECRET);
        headers.extra().put("X-Forwarded-Proto", "http");
        var response = call(HttpMethod.POST, "/api/mesh/gossip", null, headers);
        assertEquals(403, response.status());
        assertTrue(response.body().contains("https_required"));
    }
}
