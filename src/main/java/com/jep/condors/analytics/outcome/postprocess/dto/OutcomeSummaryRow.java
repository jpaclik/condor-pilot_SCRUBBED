package com.jep.condors.analytics.outcome.postprocess.dto;

public interface OutcomeSummaryRow {
    long getTrades();
    double getAvgPlPercent();
    double getWinRate();
    double getAvgTimeInTradeDays();
}
