package com.jep.condors.analytics.shadow;

public record ShadowTradePathStats(
        double maxProfitPct,
        double maxDrawdownPct,
        double finalPnlPct,
        int currentDte,
        boolean hasDataGap
) {}

