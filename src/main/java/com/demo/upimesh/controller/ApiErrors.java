package com.demo.upimesh.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalidInput(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("error", "invalid_request",
                "message", "Check demo accounts, amount, node, TTL and four-digit demo PIN."));
    }
}
