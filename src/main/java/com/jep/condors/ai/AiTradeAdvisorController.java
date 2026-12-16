package com.jep.condors.ai;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.ai.dto.AiCandidateSnapshot;
import com.jep.condors.ai.dto.AiExplanation;

@RestController
@RequestMapping("/api/ai")
public class AiTradeAdvisorController {

    private final AiTradeAdvisorService aiTradeAdvisorService;

    public AiTradeAdvisorController(AiTradeAdvisorService aiTradeAdvisorService) {
        this.aiTradeAdvisorService = aiTradeAdvisorService;
    }

    @PostMapping("/candidate-explanation")
    public AiExplanation explainCandidate(@RequestBody AiCandidateSnapshot snapshot) {
        return aiTradeAdvisorService.explainCandidate(snapshot);
    }
}