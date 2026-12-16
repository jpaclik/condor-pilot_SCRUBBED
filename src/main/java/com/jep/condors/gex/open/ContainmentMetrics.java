package com.jep.condors.gex.open;

public record ContainmentMetrics(
        double wallStrike,
        double expectedMove,
        double distEm,          // directional expected-move distance (signed)
        double containmentScore // 0..1
) {}