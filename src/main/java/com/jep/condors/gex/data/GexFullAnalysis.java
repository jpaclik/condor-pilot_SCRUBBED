package com.jep.condors.gex.data;

import java.util.List;

import com.jep.condors.gex.open.GexCluster;

public record GexFullAnalysis(
        GexContext gex,
        List<GexCluster> putClusters,
        List<GexCluster> callClusters
) {}