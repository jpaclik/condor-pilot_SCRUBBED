package com.jep.condors.gex.search;

import java.util.List;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.SpreadTypeDecider;

public record StrategyDecisionResult(
        SpreadTypeDecider.Result spreadDecision,
        List<ScoredSpread> putSpreads,
        List<ScoredSpread> callSpreads,
        TechnicalRegimeSnapshot technicalRegime,
        boolean gexRegimeSticky
) {

    public static StrategyDecisionResult expertObserved(
            SpreadTypeDecider.SpreadDecision decision,
            TechnicalRegimeSnapshot technicalRegime,
            boolean gexRegimeSticky
    ) {
        return new StrategyDecisionResult(
                new SpreadTypeDecider.Result(
                        decision,
                        "Expert observed (no optimizer search)",
                        0.0
                ),
                List.of(),   // no enumerated PUT spreads
                List.of(),   // no enumerated CALL spreads
                technicalRegime,
                gexRegimeSticky
        );
    }
}
