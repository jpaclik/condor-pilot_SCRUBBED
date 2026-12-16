package com.jep.condors.gex.visual;

import java.time.Instant;
import java.util.List;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

@Getter
@Builder
@Jacksonized
public class GexChartSnapshot {

    private final Long positionId;

    private final String symbol;
    private final Instant capturedAt;

    private final double spot;

    private final List<Double> strikes;
    private final List<Double> netGamma;

    private final Double shortPut;
    private final Double longPut;
    private final Double shortCall;
    private final Double longCall;

    private final String logicVersion;
}
