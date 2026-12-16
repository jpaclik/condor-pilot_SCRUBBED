package com.jep.condors.analytics.outcome.postprocess;

import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.postprocess.dto.*;
import com.jep.condors.analytics.outcome.postprocess.repo.PositionOutcomeAnalyticsRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PositionOutcomeAnalyticsService {

    private final PositionOutcomeAnalyticsRepository repo;

    public OutcomeSummaryRow overallSummary() {
        return repo.getOverallSummary();
    }

    public List<RegimePerformanceRow> regimePerformance() {
        return repo.getRegimePerformance();
    }

    public List<GexPerformanceRow> gexPerformance() {
        return repo.getGexPerformance();
    }

    public List<RollEffectivenessRow> rollEffectiveness() {
        return repo.getRollEffectiveness();
    }

    public List<ScoreValidationRow> compositeScoreValidation() {
        return repo.getCompositeScoreValidation();
    }

    public List<ScoreGexCrossTabRow> scoreGexCrossTab() {
        return repo.getScoreGexCrossTab();
    }
}
