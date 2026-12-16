package com.jep.condors.analytics.outcome.postprocess.dto;

import com.jep.condors.analytics.outcome.*;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class RegimePerformanceRow {
    private SmaRegime smaRegime;
    private RsiBucket rsiBucket;
    private IvrBucket ivrBucket;

    private long trades;
    private double avgPlPercent;
    private double winRate;
}
