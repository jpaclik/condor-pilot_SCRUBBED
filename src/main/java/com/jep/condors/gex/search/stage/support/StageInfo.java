package com.jep.condors.gex.search.stage.support;

public record StageInfo(
        String stageKey,
        String stageTitle,
        int stageOrder,
        boolean hasKnobs
) {}
