package com.jep.condors.gex.search;

import java.util.List;

import com.jep.condors.gex.open.GexCluster;

public record GexAnalysis(
        double totalGex,
        List<GexCluster> putClusters,
        List<GexCluster> callClusters,
        double putWallConfidence,
        double callWallConfidence
) {
}
