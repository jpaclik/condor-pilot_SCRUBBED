package com.jep.condors.gex.search;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.open.SpreadTypeDecider;
import com.jep.condors.gex.open.StrategyMode;
import com.jep.condors.indicators.PositionTypeRecommender;
import com.jep.condors.indicators.UnderlyingTechnicalService;
import com.jep.condors.indicators.PositionTypeRecommender.Inputs;
import com.jep.condors.indicators.PositionTypeRecommender.RecommendationResult;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
@RequiredArgsConstructor
public class StrategyDecisionEngine {

    private final UnderlyingTechnicalService technicals;
    private final TechnicalSnapshotBuilder technicalSnapshotBuilder;

    /**
     * "Sticky" means: regime is materially non-zero AND there is meaningful structural containment.
     * Keep this aligned with other parts of the system (e.g., GexSuggestionService).
     */
    private static final double GEX_POS_THRESHOLD = 1_500_000.0;

    /** A wallConfidence at/above this is treated as "meaningful structure" for gating / pruning. */
    private static final double MEANINGFUL_WALL_CONF = 0.50;

    public StrategyDecisionResult decide(
            String symbol,
            double spot,
            int dte,
            double ivRank,
            double gexRegime,
            List<GexCluster> putClusters,
            List<GexCluster> callClusters,
            List<ScoredSpread> spreadsForSymbol,
            boolean allowIronCondors
    ) {

        // ------------------------------------------------------------
        // Partition spreads by side
        // ------------------------------------------------------------
        List<ScoredSpread> putSpreads = new ArrayList<>();
        List<ScoredSpread> callSpreads = new ArrayList<>();

        if (spreadsForSymbol != null) {
            for (ScoredSpread s : spreadsForSymbol) {
                if (s == null) {
                    continue;
                }
                if (s.isCall()) {
                    callSpreads.add(s);
                } else {
                    putSpreads.add(s);
                }
            }
        }

        // ------------------------------------------------------------
        // Raw technical indicators (single fetch)
        // ------------------------------------------------------------
        var ti = technicals.getTechnicalIndicators(
                symbol,
                LocalDate.now().minusDays(300),
                LocalDate.now()
        );

        Inputs techIn = new Inputs();
        techIn.symbol = symbol;
        techIn.price = spot;
        techIn.ivRank = ivRank;
        techIn.sma30 = ti.getSma30();
        techIn.sma200 = ti.getSma200();
        techIn.rsi14 = ti.getRsi14();
        techIn.macd = ti.getMacd();
        techIn.macdSignal = ti.getMacdSignal();
        techIn.macdHist = ti.getMacdHist();
        techIn.atr14 = ti.getAtr14();
        techIn.dte = dte;
        techIn.hasEarningsSoon = false;
        techIn.adx14 = ti.getAdx14();
        techIn.plusDI = ti.getPlusDI();
        techIn.minusDI = ti.getMinusDI();

        // ------------------------------------------------------------
        // Canonical technical regime snapshot (shared with learning)
        // ------------------------------------------------------------
        TechnicalRegimeSnapshot techSnapshot =
                technicalSnapshotBuilder.build(symbol, spot, ivRank);

        PositionTypeRecommender recommender = new PositionTypeRecommender();
        RecommendationResult techResult =
                recommender.recommend(techIn, symbol);

        // ------------------------------------------------------------
        // GEX clusters: pick DOMINANT clusters (not "first")
        // ------------------------------------------------------------
        GexCluster putCluster = GexCluster.pickDominantCluster(putClusters);
        GexCluster callCluster = GexCluster.pickDominantCluster(callClusters);

        double putConf = (putCluster == null ? 0.0 : putCluster.getWallConfidence());
        double callConf = (callCluster == null ? 0.0 : callCluster.getWallConfidence());

        boolean hasMeaningfulPutStructure = putCluster != null && putConf >= MEANINGFUL_WALL_CONF;
        boolean hasMeaningfulCallStructure = callCluster != null && callConf >= MEANINGFUL_WALL_CONF;

        boolean gexRegimeSticky =
                (Math.abs(gexRegime) >= GEX_POS_THRESHOLD)
                && (hasMeaningfulPutStructure || hasMeaningfulCallStructure);

        int techScore = Math.max(
                techResult.scores.getIcScore(),
                Math.max(
                        techResult.scores.getPutScore(),
                        techResult.scores.getCallScore()
                )
        );

        log.debug(
                "{} SpreadTypeDecider INPUT: techScore={} rsi={} macdHist={} regime={} putWallConf={} callWallConf={}",
                symbol,
                String.format("%.3f", (double) techScore),
                String.format("%.2f", techIn.rsi14),
                String.format("%.3f", techIn.macdHist),
                String.format("%.3f", gexRegime),
                (putCluster == null ? "n/a" : String.format("%.3f", putConf)),
                (callCluster == null ? "n/a" : String.format("%.3f", callConf))
        );

        // ------------------------------------------------------------
        // STRUCTURE-AWARE pruning:
        // If ONLY one side has meaningful structure, do not allow the optimizer to
        // select the unsupported side by passing an empty list for that side.
        //
        // This keeps logic localized to this engine (no SpreadTypeDecider changes).
        // ------------------------------------------------------------
        List<ScoredSpread> prunedPutSpreads = putSpreads;
        List<ScoredSpread> prunedCallSpreads = callSpreads;

        if (hasMeaningfulPutStructure && !hasMeaningfulCallStructure) {
            prunedCallSpreads = List.of();
            log.debug("{} STRUCTURE_PRUNE: callSpreads cleared (putConf={} callConf={})",
                    symbol, String.format("%.3f", putConf), String.format("%.3f", callConf));
        } else if (hasMeaningfulCallStructure && !hasMeaningfulPutStructure) {
            prunedPutSpreads = List.of();
            log.debug("{} STRUCTURE_PRUNE: putSpreads cleared (putConf={} callConf={})",
                    symbol, String.format("%.3f", putConf), String.format("%.3f", callConf));
        } else {
            // Both meaningful, or neither meaningful -> keep both lists.
            // (Your downstream structural gate in SearchSpreadsWithGex can still block no-structure cases.)
        }

        // ------------------------------------------------------------
        // Global optimizer decision
        // ------------------------------------------------------------
        SpreadTypeDecider spreadTypeDecider = new SpreadTypeDecider();
        StrategyMode strategyMode = allowIronCondors ? StrategyMode.IC_ENABLED : StrategyMode.VERTICAL_ONLY;

        SpreadTypeDecider.Result spreadDecision =
                spreadTypeDecider.decide(
                        strategyMode,
                        techResult,
                        putCluster,
                        callCluster,
                        gexRegime,
                        spot,
                        prunedPutSpreads,
                        prunedCallSpreads
                );

        log.debug(
                "{} FINAL SpreadTypeDecision → {} (score={}, targetΔ={}, rationale={})",
                symbol,
                spreadDecision.decision,
                String.format("%.3f", spreadDecision.score),
                String.format("%.3f", spreadDecision.targetDelta),
                spreadDecision.rationale
        );

        return new StrategyDecisionResult(
                spreadDecision,
                putSpreads,          // keep original lists for debugging/UI if needed
                callSpreads,
                techSnapshot,
                gexRegimeSticky
        );
    }
}
