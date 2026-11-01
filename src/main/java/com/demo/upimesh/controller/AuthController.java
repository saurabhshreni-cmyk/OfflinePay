package com.demo.upimesh.controller;

import com.demo.upimesh.config.OperatorAccess;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Lets the dashboard learn the access policy and verify an operator credential. Never returns secrets. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final OperatorAccess access;

    public AuthController(OperatorAccess access) { this.access = access; }

    /** Public. */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("authRequired", access.required()));
    }

    /** Reaches the controller only for an authenticated operator (or always, in open local mode). */
    @GetMapping("/session")
    public ResponseEntity<Map<String, Object>> session() {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("operator", true));
    }
}
