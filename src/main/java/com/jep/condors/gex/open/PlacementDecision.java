package com.jep.condors.gex.open;

import java.util.List;

public record PlacementDecision(
        PlacementMode mode,
        double regimeStrengthScore,   // 0..1
        List<String> reasons,
        String policyVersion
) {}