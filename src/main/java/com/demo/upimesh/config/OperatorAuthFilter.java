package com.demo.upimesh.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Runs before Spring Security's Basic authentication. It refuses credentials sent over plain HTTP
 * behind a TLS-terminating proxy, blocks locked-out clients, and feeds the failure counter.
 */
public class OperatorAuthFilter extends OncePerRequestFilter {
    private final LoginThrottle throttle;

    public OperatorAuthFilter(LoginThrottle throttle) { this.throttle = throttle; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (request.getHeader("Authorization") == null) { chain.doFilter(request, response); return; }
        if ("http".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))) {
            reject(response, 403, "https_required", "Operator credentials are only accepted over HTTPS.", 0);
            return;
        }
        String client = request.getRemoteAddr();
        long wait = throttle.retryAfterSeconds(client);
        if (wait > 0) {
            reject(response, 429, "too_many_attempts", "Too many failed sign-in attempts. Try again later.", wait);
            return;
        }
        chain.doFilter(request, response);
        if (response.getStatus() == 401) throttle.recordFailure(client);
        else if (response.getStatus() < 400) throttle.recordSuccess(client);
    }

    private void reject(HttpServletResponse response, int status, String code, String message, long retryAfter)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        if (retryAfter > 0) response.setHeader("Retry-After", String.valueOf(retryAfter));
        response.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
