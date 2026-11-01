package com.demo.upimesh.config;

import java.util.Set;

/**
 * Whether mutating simulator endpoints require the operator credential.
 *
 * <p>Authentication is required whenever an operator password is configured, and it is mandatory
 * (the application refuses to start without a strong password) when the server is bound to any
 * non-loopback address. A loopback-only run with no password keeps the open local experience.
 */
public record OperatorAccess(boolean required) {
    public static final int MIN_PASSWORD_LENGTH = 16;
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    public static OperatorAccess resolve(String password, String bindAddress) {
        boolean hasPassword = password != null && !password.isBlank();
        boolean loopbackOnly = bindAddress != null && LOOPBACK.contains(bindAddress.trim().toLowerCase());
        if (!hasPassword && loopbackOnly) return new OperatorAccess(false);
        if (!hasPassword) {
            throw new IllegalStateException("OPERATOR_PASSWORD must be set when the server is reachable beyond "
                    + "this machine. Refusing to start without operator protection.");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException("OPERATOR_PASSWORD must be at least " + MIN_PASSWORD_LENGTH
                    + " characters long. Refusing to start with a weak operator credential.");
        }
        return new OperatorAccess(true);
    }
}
