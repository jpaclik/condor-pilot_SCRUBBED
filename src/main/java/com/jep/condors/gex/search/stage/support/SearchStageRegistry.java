package com.jep.condors.gex.search.stage.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

@Component
public class SearchStageRegistry {

    private final Map<String, AbstractSearchStage> stages = new LinkedHashMap<>();

    public SearchStageRegistry(List<AbstractSearchStage> stageList) {
        for (AbstractSearchStage stage : stageList) {
            stages.put(stage.stageKey(), stage);
        }
    }

    public AbstractSearchStage get(String key) {
        return stages.get(key);
    }

    public List<AbstractSearchStage> all() {
        return new ArrayList<>(stages.values());
    }
}