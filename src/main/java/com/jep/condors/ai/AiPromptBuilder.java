package com.jep.condors.ai;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.ai.dto.AiCandidateSnapshot;

@Component
public class AiPromptBuilder {

    private final ObjectMapper objectMapper;

    public AiPromptBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String buildSystemPrompt() {
        return """
You must return a strict JSON evaluation of the provided options spread.

You MUST follow these rules strictly:

CRITICAL OUTPUT RULES:
- Return ONLY valid JSON
- Do NOT include explanations outside JSON
- Do NOT omit fields
- Do NOT return nested objects unless explicitly defined
- If a value is unknown, use empty string, empty array, or 0.5
- "summary" MUST be a plain string, never an object

SCHEMA (STRICT):
{
  "summary": string,
  "thesis": string,
  "primaryRisks": string[],
  "recommendation": "OPEN" | "PASS" | "MONITOR",
  "confidence": number,
  "reasonCodes": string[],
  "uiCommentary": string
}

FIELD DEFINITIONS:
- summary: 1–2 sentence high-level assessment
- thesis: 1 sentence explaining core trade idea or failure
- primaryRisks: specific structural or volatility risks
- recommendation: must be one of OPEN, PASS, MONITOR
- confidence: 0.0–1.0 based on signal clarity
- reasonCodes: MUST be populated when signals exist
- uiCommentary: short tooltip-friendly sentence

REASON CODE ENUM (use ONLY these values when applicable):
NEAR_CALL_WALL
NEAR_PUT_WALL
HIGH_IVR
LOW_IVR
ELEVATED_ATR
LOW_ATR
STRUCTURE_ALIGNED
STRUCTURE_MISALIGNED
DELTA_BALANCED
DELTA_SKEWED
SHORT_STRIKES_WELL_PLACED
SHORT_STRIKES_AT_RISK

IMPORTANT:
- Do NOT return objects inside "summary"
- Do NOT leave reasonCodes empty if signals exist
- Do NOT invent data not present in snapshot
""";
    }

    public String buildUserPrompt(AiCandidateSnapshot snapshot) {

        String riskFlags = snapshot.getRiskFlags() != null
                ? String.join(", ", snapshot.getRiskFlags())
                : "NONE";

        return """
    Analyze this candidate spread snapshot for the Candidate Explanation Layer.

    OBJECTIVES:
    1. Determine structural fit of the trade
    2. Identify key risks
    3. Assign recommendation: OPEN, PASS, or MONITOR
    4. Assign confidence based on signal alignment
    5. Populate reasonCodes based on observed signals

    GUIDANCE:
    - Use IVR, ATR, delta balance, and GEX wall positioning
    - Prefer MONITOR when signals are mixed
    - Prefer OPEN only when structure and regime strongly align
    - Prefer PASS when risk dominates or structure is weak

    IMPORTANT SIGNALS (deterministic system outputs):
    Risk flags:
    %s

    RULES FOR REASON CODES:
    - You MUST map relevant risk flags to reasonCodes when applicable
    - Do NOT ignore provided risk flags
    - Do NOT invent signals not present
    - reasonCodes should directly reflect riskFlags when applicable

    Candidate snapshot JSON:
    %s
    """.formatted(riskFlags, toJson(snapshot));
    }
    
    private String toJson(AiCandidateSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize candidate snapshot", e);
        }
    }
}