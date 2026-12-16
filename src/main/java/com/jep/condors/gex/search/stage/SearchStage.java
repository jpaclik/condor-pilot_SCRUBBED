package com.jep.condors.gex.search.stage;

import java.util.List;

import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;

public interface SearchStage {

    String stageKey();			// Unique string - used in client URL
    int stageOrder();			// Pipeline stage order

    StageResult execute(SearchLedger ledger);

    default void validatePreconditions(SearchLedger ledger) {
    }
    
    default List<TuningKnobDefinition> tuningKnobs() {
        return List.of();
    }
}
