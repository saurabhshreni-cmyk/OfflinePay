package com.demo.upimesh.controller;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.service.RiskModelService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Readiness probe for hosting platforms. Reports only coarse component status: no balances,
 * keys, counts or configuration values. The advisory risk model is optional, so a missing
 * model degrades that component without failing readiness.
 */
@RestController
public class HealthController {
    private final AccountRepository accounts;
    private final RiskModelService riskModel;

    public HealthController(AccountRepository accounts, RiskModelService riskModel) {
        this.accounts = accounts;
        this.riskModel = riskModel;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        boolean databaseUp;
        try {
            databaseUp = accounts.count() > 0;
        } catch (RuntimeException failure) {
            databaseUp = false;
        }
        Map<String, String> body = new LinkedHashMap<>();
        body.put("status", databaseUp ? "UP" : "DOWN");
        body.put("database", databaseUp ? "UP" : "DOWN");
        body.put("riskModel", riskModel.isAvailable() ? "available" : "unavailable");
        return ResponseEntity.status(databaseUp ? 200 : 503)
                .header("Cache-Control", "no-store").body(body);
    }
}
