package com.demo.upimesh.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.util.List;

/** Evaluates the existing exported scaler/logistic model. No payment dependencies. */
@Service
public class RiskModelService {
    public static final String VERSION = "synthetic-logistic-v1";
    public static final List<String> FEATURES = List.of("amount", "balance_ratio", "recent_count");
    private final Resource model;
    private final ObjectMapper json = new ObjectMapper();

    public RiskModelService(@Value("${offlinepay.risk.model:file:ml/model.json}") Resource model) {
        this.model = model;
    }

    /** Cheap readiness check: the model resource exists and can be opened. */
    public boolean isAvailable() {
        return model.exists() && model.isReadable();
    }

    public record Assessment(String status, Double score, String category, String modelVersion,
                             String reason, boolean advisoryOnly) {
        public static Assessment unavailable(String reason) {
            return new Assessment("unavailable", null, null, null, reason, true);
        }
    }

    public Assessment assess(double amount, double balanceRatio, int recentCount) {
        double[] features = {amount, balanceRatio, recentCount};
        for (double feature : features) {
            if (!Double.isFinite(feature) || feature < 0 || feature > 1_000_000) {
                return Assessment.unavailable("feature_out_of_range");
            }
        }
        if (amount == 0) return Assessment.unavailable("feature_out_of_range");
        // Load the small model each preview: removal/corruption is visible, no stale fallback.
        try (var input = model.getInputStream()) {
            byte[] bytes = input.readNBytes(16385);
            if (bytes.length > 16384) return Assessment.unavailable("invalid_model");
            JsonNode root = json.readTree(bytes);
            if (root == null || !VERSION.equals(root.path("version").asText())
                    || !root.path("features").equals(json.valueToTree(FEATURES))
                    || number(root.path("threshold")) != 0.5) {
                return Assessment.unavailable("invalid_model");
            }
            double[] mean = vector(root.path("mean"));
            double[] scale = vector(root.path("scale"));
            double[] coefficients = vector(root.path("coefficients"));
            double logit = number(root.path("intercept"));
            for (int i = 0; i < features.length; i++) {
                if (scale[i] <= 0) return Assessment.unavailable("invalid_model");
                logit += (features[i] - mean[i]) / scale[i] * coefficients[i];
            }
            if (!Double.isFinite(logit)) return Assessment.unavailable("inference_failed");
            double score = 1 / (1 + Math.exp(-Math.max(-700, Math.min(700, logit))));
            return new Assessment("available", score, score >= 0.5 ? "ELEVATED" : "BELOW_THRESHOLD",
                    VERSION, null, true);
        } catch (IOException | IllegalArgumentException e) {
            return Assessment.unavailable("model_unavailable_or_invalid");
        }
    }

    private static double number(JsonNode node) {
        if (!node.isNumber() || !Double.isFinite(node.doubleValue())) throw new IllegalArgumentException("Invalid model number");
        return node.doubleValue();
    }
    private static double[] vector(JsonNode node) {
        if (!node.isArray() || node.size() != 3) throw new IllegalArgumentException("Invalid model vector");
        return new double[]{number(node.get(0)), number(node.get(1)), number(node.get(2))};
    }
}
