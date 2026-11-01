package com.demo.upimesh;

import com.demo.upimesh.config.OperatorAccess;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Fail-closed startup policy for the operator credential. */
class OperatorAccessPolicyTest {
    private static final String STRONG = "a-long-enough-test-secret";

    @Test void loopbackWithoutPasswordIsOpenForLocalDevelopment() {
        for (String bind : new String[]{"127.0.0.1", "localhost", "::1", "[::1]"}) {
            assertFalse(OperatorAccess.resolve("", bind).required(), bind);
        }
    }

    @Test void publicBindWithoutPasswordFailsClosed() {
        for (String bind : new String[]{"0.0.0.0", "::", "", "10.0.0.5"}) {
            assertThrows(IllegalStateException.class, () -> OperatorAccess.resolve("  ", bind), bind);
        }
    }

    @Test void shortPasswordIsRefusedWithoutEchoingIt() {
        var error = assertThrows(IllegalStateException.class, () -> OperatorAccess.resolve("short-secret", "0.0.0.0"));
        assertFalse(error.getMessage().contains("short-secret"));
        assertThrows(IllegalStateException.class, () -> OperatorAccess.resolve("short-secret", "127.0.0.1"));
    }

    @Test void configuredPasswordEnablesAuthenticationEvenOnLoopback() {
        assertTrue(OperatorAccess.resolve(STRONG, "127.0.0.1").required());
        assertTrue(OperatorAccess.resolve(STRONG, "0.0.0.0").required());
    }
}
