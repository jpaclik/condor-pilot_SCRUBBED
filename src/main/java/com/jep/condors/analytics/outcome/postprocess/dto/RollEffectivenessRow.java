package com.jep.condors.analytics.outcome.postprocess.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class RollEffectivenessRow {
    private int rollCount;
    private long trades;
    private double avgPlPercent;
    private double avgTimeInTradeDays;
}
