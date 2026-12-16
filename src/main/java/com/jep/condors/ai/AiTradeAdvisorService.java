package com.jep.condors.ai;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jep.condors.ai.OpenAiResponseModels.Content;
import com.jep.condors.ai.OpenAiResponseModels.Message;
import com.jep.condors.ai.OpenAiResponseModels.Output;
import com.jep.condors.ai.OpenAiResponseModels.ResponsesRequest;
import com.jep.condors.ai.OpenAiResponseModels.ResponsesResponse;
import com.jep.condors.ai.dto.AiCandidateSnapshot;
import com.jep.condors.ai.dto.AiExplanation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiTradeAdvisorService {

    private final OpenAiProperties properties;
    private final AiPromptBuilder promptBuilder;
    private final AiRecommendationParser parser;
    private final WebClient webClient;
    
    private final AiExplanationCacheRepository cacheRepository;
    private final ObjectMapper objectMapper;

    private final Map<String, AiExplanation> memoryCache = new ConcurrentHashMap<>();

    public AiExplanation explainCandidate(AiCandidateSnapshot snapshot) {

        if (!properties.isEnabled()) {
            return disabledExplanation();
        }

        String hash = hashSnapshot(snapshot);

        // --------------------------------------------------
        // 1. In-memory cache (fastest)
        // --------------------------------------------------
        AiExplanation mem = memoryCache.get(hash);
        if (mem != null) {
            log.info("AI CACHE HIT (MEMORY) hash={}", hash);
            return mem;
        }

        // --------------------------------------------------
        // 2. DB cache
        // --------------------------------------------------
        var cached = cacheRepository.findBySnapshotHash(hash);

        if (cached.isPresent()) {
            log.info("AI CACHE HIT (DB) hash={}", hash);

            AiExplanation parsed = parser.parse(cached.get().getResponseJson());
            memoryCache.put(hash, parsed);
            return parsed;
        }

        // --------------------------------------------------
        // 3. Call OpenAI
        // --------------------------------------------------
        log.info("AI CACHE MISS → calling OpenAI symbol={}", snapshot.getSymbol());

        ResponsesRequest request = buildRequest(snapshot);

        ResponsesResponse response;

        try {
            response = webClient.post()
                    .uri("/responses")
                    .bodyValue(request)
                    .retrieve()
                    .bodyToMono(ResponsesResponse.class)
                    .timeout(Duration.ofSeconds(properties.getTimeoutSeconds()))
                    .block();
        } catch (Exception e) {
            log.warn("AI call failed for {}: {}", snapshot.getSymbol(), e.getMessage());
            return disabledExplanation();
        }

        String json = extractText(response);

        log.info("OpenAI response received for {}: {}", snapshot.getSymbol(), json);

        AiExplanation parsed;

        try {
            parsed = parser.parse(json);
        } catch (Exception e) {
            log.warn("Failed to parse AI explanation JSON: {}", json);
            return disabledExplanation();
        }

        // --------------------------------------------------
        // 4. Persist cache
        // --------------------------------------------------
        try {
            cacheRepository.save(
                    AiExplanationCacheEntity.builder()
                            .snapshotHash(hash)
                            .responseJson(json)
                            .createdAt(LocalDateTime.now())
                            .build()
            );
        } catch (Exception e) {
            log.warn("Failed to persist AI cache hash={}", hash);
        }

        memoryCache.put(hash, parsed);

        return parsed;
    }
    
    private String hashSnapshot(AiCandidateSnapshot snapshot) {
        try {
            String json = objectMapper.writeValueAsString(snapshot);
            return org.apache.commons.codec.digest.DigestUtils.sha256Hex(json);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to hash snapshot", e);
        }
    }
    
    private String extractText(ResponsesResponse response) {

        if (response == null || response.getOutput() == null) {
            throw new IllegalStateException("OpenAI response missing output");
        }

        for (Output o : response.getOutput()) {

            if (o.getContent() == null) {
                continue;
            }

            for (Content c : o.getContent()) {

                if ("output_text".equals(c.getType()) || "text".equals(c.getType())) {

                    if (c.getText() != null && !c.getText().isBlank()) {
                        return c.getText();
                    }
                }
            }
        }

        throw new IllegalStateException("No text content found in OpenAI response");
    }

    private ResponsesRequest buildRequest(AiCandidateSnapshot snapshot) {

        ResponsesRequest request = new ResponsesRequest();
        request.setModel(properties.getModel());
        request.setStore(Boolean.FALSE);

        request.setInput(List.of(
                new Message(
                        "system",
                        List.of(new Content("input_text", promptBuilder.buildSystemPrompt()))
                ),
                new Message(
                        "user",
                        List.of(new Content("input_text", promptBuilder.buildUserPrompt(snapshot)))
                )
        ));

        return request;
    }

    private AiExplanation fallbackExplanation() {

        AiExplanation explanation = new AiExplanation();
        explanation.setSummary("AI unavailable");
        explanation.setThesis("Fallback used due to API failure");
        explanation.setRecommendation("MONITOR");
        explanation.setConfidence(0.0);
        explanation.setPrimaryRisks(List.of());
        explanation.setReasonCodes(List.of("AI_UNAVAILABLE"));
        explanation.setUiCommentary("AI unavailable");

        return explanation;
    }

    private AiExplanation disabledExplanation() {

        AiExplanation explanation = new AiExplanation();
        explanation.setSummary("AI disabled");
        explanation.setThesis("AI disabled");
        explanation.setRecommendation("MONITOR");
        explanation.setConfidence(0.0);
        explanation.setPrimaryRisks(List.of());
        explanation.setReasonCodes(List.of());
        explanation.setUiCommentary("AI disabled");

        return explanation;
    }
}