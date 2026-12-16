package com.jep.condors.ai;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.ai.dto.AiExplanation;

@Component
public class AiRecommendationParser {

    private static final Set<String> ALLOWED_RECOMMENDATIONS =
            Set.of("OPEN", "PASS", "MONITOR");

    private static final Set<String> ALLOWED_REASON_CODES =
            Set.of(
                    "NEAR_CALL_WALL",
                    "NEAR_PUT_WALL",
                    "HIGH_IVR",
                    "WEAK_WALL_CONFIDENCE",
                    "BEARISH_DRIFT",
                    "BULLISH_DRIFT",
                    "DELTA_TOO_WIDE",
                    "UNFAVORABLE_RISK_REWARD",
                    "STRUCTURE_ALIGNED",
                    "STRUCTURE_MISALIGNED"
            );

    private final ObjectMapper objectMapper;

    public AiRecommendationParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public AiExplanation parse(String json) {

        try {

            JsonNode root = objectMapper.readTree(json);

            AiExplanation explanation = new AiExplanation();

            // --- summary ---
            JsonNode summaryNode = root.get("summary");

            if (summaryNode != null) {
                if (summaryNode.isTextual()) {
                    explanation.setSummary(summaryNode.asText());
                } else if (summaryNode.isObject()) {
                    // flatten fit + misfit
                    String fit = summaryNode.has("fit") ? summaryNode.get("fit").asText() : "";
                    String misfit = summaryNode.has("misfit") ? summaryNode.get("misfit").asText() : "";
                    explanation.setSummary((fit + " " + misfit).trim());
                }
            }

            // --- thesis ---
            explanation.setThesis(
                    root.has("thesis") ? root.get("thesis").asText() : ""
            );

            // --- primary risks ---
            if (root.has("primaryRisks") && root.get("primaryRisks").isArray()) {
                List<String> risks = objectMapper.convertValue(
                        root.get("primaryRisks"),
                        new TypeReference<List<String>>() {}
                );
                explanation.setPrimaryRisks(risks);
            } else {
                explanation.setPrimaryRisks(List.of());
            }

            // --- recommendation ---
            explanation.setRecommendation(
                    root.has("recommendation") ? root.get("recommendation").asText() : "MONITOR"
            );

            // --- confidence ---
            explanation.setConfidence(
                    root.has("confidence") ? root.get("confidence").asDouble() : 0.5
            );

            // --- reason codes ---
            if (root.has("reasonCodes") && root.get("reasonCodes").isArray()) {
                List<String> codes = objectMapper.convertValue(
                        root.get("reasonCodes"),
                        new TypeReference<List<String>>() {}
                );
                explanation.setReasonCodes(codes);
            } else {
                explanation.setReasonCodes(List.of());
            }

            // --- ui commentary ---
            explanation.setUiCommentary(
                    root.has("uiCommentary") ? root.get("uiCommentary").asText() : ""
            );

            sanitize(explanation);

            return explanation;

        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse AI explanation JSON: " + json, e);
        }
    }
    
    private void sanitize(AiExplanation explanation) {
        if (explanation.getRecommendation() == null ||
                !ALLOWED_RECOMMENDATIONS.contains(explanation.getRecommendation())) {
            explanation.setRecommendation("MONITOR");
        }

        if (explanation.getConfidence() == null) {
            explanation.setConfidence(0.50);
        } else {
            explanation.setConfidence(Math.max(0.0, Math.min(1.0, explanation.getConfidence())));
        }

        if (explanation.getReasonCodes() != null) {
            List<String> filtered = explanation.getReasonCodes().stream()
                    .filter(ALLOWED_REASON_CODES::contains)
                    .toList();
            explanation.setReasonCodes(filtered);
        }

        if (explanation.getPrimaryRisks() == null) {
            explanation.setPrimaryRisks(List.of());
        }

        if (explanation.getSummary() == null) {
            explanation.setSummary("");
        }

        if (explanation.getThesis() == null) {
            explanation.setThesis("");
        }

        if (explanation.getUiCommentary() == null) {
            explanation.setUiCommentary("");
        }
    }
}