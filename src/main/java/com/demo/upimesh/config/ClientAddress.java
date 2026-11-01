package com.demo.upimesh.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Resolves the client address used by the rate limiter and the sign-in lockout.
 *
 * <p>By default only the TCP peer address is used, which cannot be spoofed. Behind a reverse proxy
 * every visitor would then share the proxy's address, so a deployment may name ONE header that its
 * edge proxy sets and overwrites (for Railway, {@code X-Real-IP}) via {@code CLIENT_IP_HEADER}.
 * Only enable this when the application is reachable solely through that proxy; otherwise clients
 * could forge the header. A missing or malformed value falls back to the peer address, and
 * {@code X-Forwarded-For} is never consulted.
 */
@Component
public class ClientAddress {
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final String header;

    public ClientAddress(@Value("${offlinepay.client-ip-header:}") String header) {
        this.header = header == null || header.isBlank() ? null : header.trim();
    }

    public String of(HttpServletRequest request) {
        if (header != null) {
            String value = request.getHeader(header);
            if (value != null) {
                value = value.trim();
                if (ADDRESS.matcher(value).matches() && (value.indexOf('.') >= 0 || value.indexOf(':') >= 0)) {
                    return value.toLowerCase();
                }
            }
        }
        return request.getRemoteAddr();
    }

    /** Header name trusted for the client address, or null when only the peer address is used. */
    public String trustedHeader() { return header; }
}
