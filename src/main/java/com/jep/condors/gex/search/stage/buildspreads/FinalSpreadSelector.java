package com.jep.condors.gex.search.stage.buildspreads;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

@Component
public class FinalSpreadSelector {

    public ScoredSpread chooseBest(
            List<ScoredSpread> ranked,
            SpreadDecision side
    ) {

        return ranked.stream()
                .filter(s ->
                        (side == SpreadDecision.CALL_VERTICAL) == s.isCall()
                )
                .findFirst()
                .orElse(ranked.get(0));
    }
    
    public List<ScoredSpread> chooseTop(
            List<ScoredSpread> ranked,
            SpreadDecision side,
            int max
    ) {

        return ranked.stream()
                .filter(s -> s != null)
                .filter(s -> (side == SpreadDecision.CALL_VERTICAL) == s.isCall())
                .limit(max)
                .toList();
    }
}
