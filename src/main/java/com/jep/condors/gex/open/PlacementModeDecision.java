package com.jep.condors.gex.open;

import java.util.List;

public record PlacementModeDecision(
        PlacementMode mode,
        double regimeStrength,
        List<String> reasons,
        String policyVersion
) {}