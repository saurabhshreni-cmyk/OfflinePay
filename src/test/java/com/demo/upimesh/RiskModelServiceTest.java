package com.demo.upimesh;

import com.demo.upimesh.service.RiskModelService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import java.nio.file.*;
import java.util.HexFormat;
import java.security.MessageDigest;
import static org.junit.jupiter.api.Assertions.*;

class RiskModelServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private ObjectNode model() throws Exception { return (ObjectNode) json.readTree(Files.readAllBytes(Path.of("ml/model.json"))); }
    private RiskModelService service(ObjectNode model) throws Exception { return new RiskModelService(new ByteArrayResource(json.writeValueAsBytes(model))); }
    private void unavailable(RiskModelService.Assessment result) {
        assertEquals("unavailable", result.status()); assertNull(result.score()); assertNull(result.category()); assertTrue(result.advisoryOnly());
    }
    @Test void predictionsMatchPythonIncludingExtremeValues() throws Exception {
        var fixture = json.readTree(getClass().getResourceAsStream("/risk-parity.json"));
        assertEquals(fixture.get("model_sha256").asText(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of("ml/model.json")))));
        var service = service(model());
        for (var example : fixture.get("examples")) {
            var features = example.get("features");
            var result = service.assess(features.get(0).asDouble(), features.get(1).asDouble(), features.get(2).asInt());
            assertEquals("available", result.status());
            assertEquals(example.get("score").asDouble(), result.score(), 1e-12);
            assertEquals(result.score() >= 0.5 ? "ELEVATED" : "BELOW_THRESHOLD", result.category());
        }
    }
    @Test void missingModelDoesNotProduceScore() { unavailable(new RiskModelService(new FileSystemResource("target/no-such-risk-model.json")).assess(100, 0.2, 0)); }
    @Test void malformedJsonDoesNotProduceScore() { unavailable(new RiskModelService(new ByteArrayResource("{bad".getBytes())).assess(100, 0.2, 0)); }
    @Test void wrongFeatureOrderIsRejected() throws Exception {
        var model = model(); model.putArray("features").add("recent_count").add("amount").add("balance_ratio");
        unavailable(service(model).assess(100, 0.2, 0));
    }
    @Test void invalidPreprocessingIsRejected() throws Exception {
        var model = model(); model.putArray("scale").add(1).add(0).add(1);
        unavailable(service(model).assess(100, 0.2, 0));
        model.putArray("coefficients").add("wrong");
        unavailable(service(model).assess(100, 0.2, 0));
    }
    @Test void inferenceOverflowIsUnavailable() throws Exception {
        var model = model(); model.putArray("coefficients").add(1e308).add(1e308).add(1e308);
        var result = service(model).assess(1_000_000, 1_000_000, 1_000_000);
        unavailable(result); assertEquals("inference_failed", result.reason());
    }
    @Test void nonFiniteOrOutOfRangeFeaturesAreUnavailable() throws Exception {
        var service = service(model());
        unavailable(service.assess(100, Double.NaN, 0));
        unavailable(service.assess(0, 0, 0));
        unavailable(service.assess(100, 1_000_001, 0));
        unavailable(service.assess(100, 0.2, -1));
    }
    @Test void unsupportedVersionOrThresholdIsRejected() throws Exception {
        var model = model(); model.put("version", "unknown"); unavailable(service(model).assess(100, 0.2, 0));
        model.put("version", RiskModelService.VERSION); model.put("threshold", 0.1); unavailable(service(model).assess(100, 0.2, 0));
    }
}
