package com.jep.condors.analytics.outcome.postprocess.dto;

public interface ScoreValidationRow {
    int getScoreBucket();
    long getTrades();
    double getAvgPlPercent();
    double getWinRate();
}
