package com.demo.upimesh.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.Set;

/**
 * Basic abuse guards for the shared simulator.
 *
 * <ul>
 *   <li>Always on: API requests that declare a body larger than {@link #MAX_BODY_BYTES} get 413.
 *   Requests without a declared length (chunked) are not measured here; the ingest endpoint
 *   separately caps ciphertext size.</li>
 *   <li>Opt-in: when {@code offlinepay.hosted.rate-limit-per-minute} is above zero, each client
 *   address may make that many state-changing (POST/PUT) API calls per minute; the rest get 429.
 *   This is a small fixed-window limiter (see {@link RequestCounter}), not a substitute for a gateway or WAF.</li>
 * </ul>
 */
@Component
public class RequestGuardFilter extends OncePerRequestFilter {
    static final long MAX_BODY_BYTES = 65_536;
    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final int limitPerMinute;
    private final ClientAddress clients;
    private final RequestCounter counter;
    private final Clock clock;

    @Autowired
    public RequestGuardFilter(@Value("${offlinepay.hosted.rate-limit-per-minute:0}") int limitPerMinute,
            ClientAddress clients, RequestCounter counter) {
        this(limitPerMinute, clients, counter, Clock.systemUTC());
    }

    /** For tests that must not wait for the next minute. */
    public RequestGuardFilter(int limitPerMinute, ClientAddress clients, RequestCounter counter, Clock clock) {
        this.limitPerMinute = limitPerMinute;
        this.clients = clients;
        this.counter = counter;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(response, 413, "payload_too_large", "Request body is too large.", 0);
            return;
        }
        if (limitPerMinute > 0 && MUTATING.contains(request.getMethod())
                && counter.increment(clients.of(request), clock.millis() / 60_000) > limitPerMinute) {
            reject(response, 429, "rate_limited",
                    "Too many simulator actions. Please wait a minute.", 60);
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, int status, String code, String message,
            int retryAfterSeconds) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        if (retryAfterSeconds > 0) response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
