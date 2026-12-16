package com.jep.condors.analytics.outcome.postprocess;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.analytics.outcome.postprocess.dto.*;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/analytics/outcomes")
@RequiredArgsConstructor
public class PositionOutcomeAnalyticsController {

    private final PositionOutcomeAnalyticsService service;

    @GetMapping("/summary")
    public OutcomeSummaryRow summary() {
        return service.overallSummary();
    }

    @GetMapping("/regime")
    public List<RegimePerformanceRow> regime() {
        return service.regimePerformance();
    }

    @GetMapping("/gex")
    public List<GexPerformanceRow> gex() {
        return service.gexPerformance();
    }

    @GetMapping("/rolls")
    public List<RollEffectivenessRow> rolls() {
        return service.rollEffectiveness();
    }

    @GetMapping("/score-validation")
    public List<ScoreValidationRow> scoreValidation() {
        return service.compositeScoreValidation();
    }

    @GetMapping("/score-gex")
    public List<ScoreGexCrossTabRow> scoreGex() {
        return service.scoreGexCrossTab();
    }
}
