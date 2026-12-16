package com.jep.condors.analytics.outcome.postprocess.dto;

public interface ScoreGexCrossTabRow {
    String getScoreBand();
    String getGexBias();
    String getStrategyType();
    long getTrades();
    double getWinRate();
    double getAvgPlPercent();
}
