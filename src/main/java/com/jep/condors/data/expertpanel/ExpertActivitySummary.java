package com.jep.condors.data.expertpanel;

import java.util.List;

public record ExpertActivitySummary(
        String symbol,
        int traderCount,
        int orderCount,
        List<String> traders,
        String strategies,
        Double avgIvr,
        long mostRecentFillMs,      // epoch millis of most recent filled_et — JS computes age live
        int putShortCount,
        int callShortCount,
        Double avgPutShortOtmPct,   // OTM% at trade time, e.g. 3.2 = 3.2% OTM
        Double avgCallShortOtmPct
) {}
