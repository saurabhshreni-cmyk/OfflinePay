package com.demo.upimesh.controller;

import com.demo.upimesh.model.AccountRepository;
import com.demo.upimesh.service.RiskModelService;
import com.demo.upimesh.service.SimulationJournal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;

/** Read-only advisory preview; deliberately has no settlement/injection dependency. */
@RestController
@RequestMapping("/api/risk")
public class RiskPreviewController {
    private final AccountRepository accounts;
    private final SimulationJournal journal;
    private final RiskModelService risk;

    public RiskPreviewController(AccountRepository accounts, SimulationJournal journal, RiskModelService risk) {
        this.accounts = accounts;
        this.journal = journal;
        this.risk = risk;
    }
    public record Request(String senderVpa, String receiverVpa, BigDecimal amount) {}
    public record Features(double amount, Double balanceRatio, int recentCount) {}
    public record Preview(RiskModelService.Assessment assessment, Features features,
                          BigDecimal balanceAtPreview, String previewedAt) {}

    @PostMapping("/preview")
    public ResponseEntity<Preview> preview(@RequestBody Request request) {
        if (request == null || request.senderVpa() == null || request.receiverVpa() == null
                || request.senderVpa().equals(request.receiverVpa()) || request.amount() == null
                || request.amount().signum() <= 0 || request.amount().scale() > 2
                || request.amount().compareTo(new BigDecimal("1000000")) > 0) {
            throw new IllegalArgumentException("Invalid preview request");
        }
        var sender = accounts.findById(request.senderVpa()).orElseThrow(() -> new IllegalArgumentException("Unknown demo sender"));
        if (!accounts.existsById(request.receiverVpa())) throw new IllegalArgumentException("Unknown demo receiver");
        BigDecimal balance = sender.getBalance();
        int count = journal.recentCount(request.senderVpa());
        Double ratio = balance.signum() <= 0 ? null : request.amount().divide(balance, MathContext.DECIMAL128).doubleValue();
        var features = new Features(request.amount().doubleValue(), ratio, count);
        var assessment = ratio == null ? RiskModelService.Assessment.unavailable("balance_context_unavailable")
                : risk.assess(features.amount(), ratio, count);
        // 200 means a preview response, never payment success. Unavailability is explicit in the body.
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(new Preview(assessment, features, balance, Instant.now().toString()));
    }
}
