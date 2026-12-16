package com.jep.condors.analytics.outcome.postprocess.dto;

import com.jep.condors.gex.data.GexBias;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class GexPerformanceRow {
    private GexBias gexBias;
    private long trades;
    private double avgPlPercent;
    private double avgRolls;
    private double avgMaxDeltaBreach;
}
