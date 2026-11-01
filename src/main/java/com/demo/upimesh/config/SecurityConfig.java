package com.demo.upimesh.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

import java.time.Clock;

/**
 * Operator protection for the shared simulator.
 *
 * <ul>
 *   <li>Public: static dashboard files, {@code /health}, read-only GET endpoints and the advisory
 *   risk preview.</li>
 *   <li>Operator only: every other {@code /api} call (payments, gossip, flush, reset, node controls,
 *   bridge ingest).</li>
 * </ul>
 * Credentials are HTTP Basic over HTTPS, sent only in an {@code Authorization} header by the dashboard
 * script. There are no cookies or sessions, so CSRF does not apply; no CORS is configured, so other
 * origins cannot make browser calls. The 401 response deliberately omits {@code WWW-Authenticate} so
 * browsers never show a native prompt or cache the credential.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    static final String OPERATOR_USER = "operator";

    @Bean
    OperatorAccess operatorAccess(@Value("${offlinepay.operator.password:}") String password,
            @Value("${server.address:}") String bindAddress) {
        OperatorAccess access = OperatorAccess.resolve(password, bindAddress);
        log.info(access.required()
                ? "Operator authentication is ENABLED: mutating API calls require the operator credential."
                : "Operator authentication is disabled (loopback-only local run).");
        return access;
    }

    @Bean
    LoginThrottle loginThrottle() { return new LoginThrottle(Clock.systemUTC()); }

    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    UserDetailsService operatorUsers(OperatorAccess access, PasswordEncoder encoder,
            @Value("${offlinepay.operator.password:}") String password) {
        if (!access.required()) return new InMemoryUserDetailsManager();
        return new InMemoryUserDetailsManager(
                User.withUsername(OPERATOR_USER).password(encoder.encode(password)).roles("OPERATOR").build());
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, OperatorAccess access, LoginThrottle throttle,
            ClientAddress clients,
            @Value("${offlinepay.operator.require-forwarded-https:false}") boolean requireForwardedHttps)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(h -> h.frameOptions(f -> f.deny())
                        .contentSecurityPolicy(c -> c.policyDirectives(
                                "frame-ancestors 'none'; base-uri 'self'; object-src 'none'")));
        if (!access.required()) {
            return http.authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
        }
        log.info("Client address source for lockout and rate limits: {}; credentials require an HTTPS-forwarded request: {}",
                clients.trustedHeader() == null ? "TCP peer address" : "trusted header " + clients.trustedHeader(),
                requireForwardedHttps);
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            response.setStatus(401);
            response.setContentType("application/json");
            response.setHeader("Cache-Control", "no-store");
            String message = error instanceof BadCredentialsException
                    ? "Incorrect operator credentials." : "Operator sign-in required.";
            response.getWriter().write("{\"error\":\"unauthorized\",\"message\":\"" + message + "\"}");
        };
        return http
                .httpBasic(b -> b.authenticationEntryPoint(unauthorized))
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized))
                .addFilterBefore(new OperatorAuthFilter(throttle, clients, requireForwardedHttps), BasicAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/server-key", "/api/accounts", "/api/transactions",
                                "/api/transactions/page", "/api/transactions/{id}", "/api/mesh/state",
                                "/api/dashboard", "/api/auth/status").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/risk/preview").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/**").permitAll()
                        .anyRequest().authenticated())
                .build();
    }
}
