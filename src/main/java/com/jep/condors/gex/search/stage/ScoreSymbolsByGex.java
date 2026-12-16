package com.jep.condors.gex.search.stage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.GexWatchlistScorer;
import com.jep.condors.gex.open.GexWatchlistScorer.GexSymbolRank;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import com.jep.condors.gex.search.stage.buildspreads.BuildSpreadKnobs;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProfileDirection;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;
import com.jep.condors.gex.wall.GexWallAnalysisService;
import com.jep.condors.service.WatchlistService;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class ScoreSymbolsByGex extends AbstractSearchStage implements KnobProvider {
    private final GexWatchlistScorer gexWatchlistScorer;
    private final WatchlistService watchlistService;
    private final GexWallAnalysisService gexWallAnalysisService;

	@Override
	public String stageKey() {
		return "score-symbols-gex";
	}
	
	@Override
    public String stageTitle() {
        return "Score Symbols by Gex";
    }

	@Override
	public int stageOrder() {
		return 4;
	}
	
	@Override
	protected void executeStage(SearchLedger ledger, StageResult result) throws Exception {
		// Clear any previous results
        ledger.setFilteredGexSymbols(null);
        ledger.getWallStabilityScoreBySymbol().clear();
        ledger.getPriceInsideWallsBySymbol().clear();

		// Read tuning knobs
	    int topGexRankedQuantity  = ledger.getKnobs().get(TOP_GEX_RANKED_QTY);
	    int stabilityImpactPct    = ledger.getKnobs().get(GEX_WALL_STABILITY_IMPACT);
	    int outsidePenaltyPct     = ledger.getKnobs().get(GEX_WALL_OUTSIDE_PENALTY);
	    int highVixIvrFloor       = ledger.getKnobs().get(HIGH_VIX_IVR_FLOOR);
	    int highVixIvrPenaltyPct  = ledger.getKnobs().get(HIGH_VIX_IVR_PENALTY);

	    // Is the macro environment high-VIX? (>= 66th percentile = HIGH bucket or above)
	    boolean isHighVix = ledger.getMarketRegimeDecision() != null
	            && ledger.getMarketRegimeDecision().vixPercentile() != null
	            && ledger.getMarketRegimeDecision().vixPercentile() >= 0.66;

	    // Debit hybrid mode: when on, bearish (negative-regime) symbols are kept by the
	    // scorer so a PUT_DEBIT redirect can originate from them downstream. Off by default
	    // (and always off on live), so credit ranking is unchanged.
	    boolean debitModeEnabled = ledger.getKnobs().get(BuildSpreadKnobs.DEBIT_MODE_ENABLED) >= 1.0;

	    // Determine the dominant spread direction so the GEX scorer can weight
	    // the direction-relevant wall confidence more heavily (Fix A: 2026-06-14).
	    var mrd = ledger.getMarketRegimeDecision();
	    SpreadDecision preferredSide = null;
	    if (mrd != null) {
	        if (mrd.allowPutSpreads() && !mrd.allowCallSpreads()) {
	            preferredSide = SpreadDecision.PUT_VERTICAL;
	        } else if (mrd.allowCallSpreads() && !mrd.allowPutSpreads()) {
	            preferredSide = SpreadDecision.CALL_VERTICAL;
	        }
	    }

	    // GEX scoring for each symbol
        List<GexSymbolRank> scored =
            gexWatchlistScorer.scoreWatchlist(
            		ledger.getUnderlyingPrices(),
            		ledger.getTotalGexBySymbol(),
            		ledger.getPutWallConfBySymbol(),
            		ledger.getCallWallConfBySymbol(),
            		preferredSide,
            		debitModeEnabled
            );
        int scoredSymbols = scored.size();

        // ----------------------------------------------------------------
        // GEX Wall Alignment Gate
        // Applies two soft penalties to each symbol's score:
        //   1. Stability: score * (1 - impact + impact * stabilityScore)
        //      — symbols with frequently shifting walls lose up to stabilityImpactPct% of score
        //   2. Outside-walls: score * (1 - outsidePenaltyPct%) when live price has
        //      broken through a GEX wall (dominant put or call strike from GexContext)
        // Both default to neutral when no data is available.
        // ----------------------------------------------------------------
        String nextMonthly    = ExpirationsHelper.findNextMonthlyExpiration().toString();
        double stabilityImpact = stabilityImpactPct / 100.0;
        double outsidePenalty  = outsidePenaltyPct  / 100.0;

        List<String> candidateSymbols = scored.stream().map(GexSymbolRank::getSymbol).toList();
        Map<String, Double> stabilityScores =
                gexWallAnalysisService.getStabilityScores(candidateSymbols, nextMonthly);

        Map<String, Double>  wallStabilityMap = ledger.getWallStabilityScoreBySymbol();
        Map<String, Boolean> wallAlignedMap   = ledger.getPriceInsideWallsBySymbol();

        int wallAdjustedCount = 0;
        int ivrPenalizedCount = 0;
        List<GexSymbolRank> adjusted = new ArrayList<>(scored.size());
        for (GexSymbolRank r : scored) {
            String sym = r.getSymbol();

            // Stability score: 0.5 = neutral when no snapshot history exists yet
            double stability = stabilityScores.getOrDefault(sym, 0.5);
            double stabilityMult = 1.0 - stabilityImpact + stabilityImpact * stability;

            // Outside-wall check using live GexContext from Stage 3
            GexContext ctx = ledger.getGexBySymbol().get(sym);
            boolean priceInsideWalls = true;
            if (ctx != null) {
                double spot    = r.getSpot();
                boolean aboveCall = ctx.dominantCallStrike() != null && spot > ctx.dominantCallStrike();
                boolean belowPut  = ctx.dominantPutStrike()  != null && spot < ctx.dominantPutStrike();
                priceInsideWalls = !aboveCall && !belowPut;
            }
            double wallAlignmentMult = priceInsideWalls ? 1.0 : (1.0 - outsidePenalty);

            double rawScore      = r.getScore();
            double adjustedScore = Math.max(0.0, Math.min(1.0, rawScore * stabilityMult * wallAlignmentMult));

            if (adjustedScore < rawScore) {
                wallAdjustedCount++;
                log.debug("GEX wall gate: {} raw={} adjusted={} stability={} aligned={}",
                        sym,
                        String.format("%.3f", rawScore),
                        String.format("%.3f", adjustedScore),
                        String.format("%.2f", stability),
                        priceInsideWalls);
            }

            // High-VIX / Low-IVR penalty: in stressed macro environments, underlyings
            // whose own IV rank is thin offer poor premium-to-risk. Penalize them so
            // higher-IVR names float to the top. 0 floor = disabled.
            if (highVixIvrFloor > 0 && isHighVix) {
                double ivr = ledger.getIvrBySymbol().getOrDefault(sym, 100.0);
                if (ivr < highVixIvrFloor) {
                    double ivrMult = 1.0 - (highVixIvrPenaltyPct / 100.0);
                    adjustedScore  = Math.max(0.0, Math.min(1.0, adjustedScore * ivrMult));
                    ivrPenalizedCount++;
                    log.info("HIGH_VIX_LOW_IVR: {} ivr={} floor={} penalty={}% adjustedScore={}",
                            sym,
                            String.format("%.1f", ivr),
                            highVixIvrFloor,
                            highVixIvrPenaltyPct,
                            String.format("%.3f", adjustedScore));
                }
            }

            wallStabilityMap.put(sym, stability);
            wallAlignedMap.put(sym, priceInsideWalls);
            adjusted.add(r.toBuilder().score(adjustedScore).build());
        }

        // Re-sort after adjustments (order may have changed)
        adjusted.sort(Comparator.comparingDouble(GexSymbolRank::getScore).reversed());

        // Preserve GEX-score order (adjusted is now sorted descending by score)
        List<String> rankedSymbols = adjusted.stream()
                .map(GexSymbolRank::getSymbol)
                .toList();

        // Filter out fully-blocked symbols (loaded by stage 2 — no second API call needed).
        // Partially-blocked symbols (one side open) are intentionally included here so the
        // other side can still be searched; FilterOpenPositionSide (stage 8) handles them.
        Set<String> openPositionSymbols = ledger.getFullyBlockedPositionSymbols() != null
                ? ledger.getFullyBlockedPositionSymbols()
                : Collections.emptySet();
		List<String> riskFilteredSymbols =
	        watchlistService.filterAgainstOpenPositions(
	                rankedSymbols,
	                openPositionSymbols
	        );
		int riskFilteredSymbolsInt = riskFilteredSymbols.size();

		// Filter out highly correlated symbol pairs
        List<GexSymbolRank> diversified = adjusted.stream()
                .filter(r -> riskFilteredSymbols.contains(r.getSymbol()))
                .limit(topGexRankedQuantity)
                .toList();
        int diversifiedSymbols = diversified.size();

        result.funnel("scored", scoredSymbols);
        result.funnel("wallAdjusted", wallAdjustedCount);
        result.funnel("ivrPenalized", ivrPenalizedCount);
        result.funnel("riskFiltered", riskFilteredSymbolsInt);
        result.funnel("selected", diversifiedSymbols);

        String oneLiner = String.format(
                "scoredSymbols=%d, wallAdjusted=%d, ivrPenalized=%d, afterExistingPositionsFilter=%d, afterDiversification=%d",
                scoredSymbols, wallAdjustedCount, ivrPenalizedCount, riskFilteredSymbolsInt, diversifiedSymbols);
        buildOneLineLog(result, stageKey(), oneLiner);
        result.setSummary(oneLiner);

        ledger.setFilteredGexSymbols(diversified);
	}

	public static final TuningKnobDefinition<Integer> TOP_GEX_RANKED_QTY =
            TuningKnobDefinition.intKnob(
                    "score-symbols-gex",
                    "topGexRankedQuantity",
                    "Number of top Gex-ranked symbols used for the next stage",
                    List.of(20, 40, 60),
                    40,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Maximum score reduction (as a percentage) applied to a symbol whose GEX wall
     * has been completely unstable over the last 48 hours (stability = 0).
     * At 40%, a fully unstable wall reduces the symbol score by 40%.
     * 0 = disabled (ignore stability entirely).
     */
    public static final TuningKnobDefinition<Integer> GEX_WALL_STABILITY_IMPACT =
            TuningKnobDefinition.intKnob(
                    "score-symbols-gex",
                    "gexWallStabilityImpact",
                    "Max score reduction (%) when GEX wall stability is 0% over the last 48 h (0 = disabled)",
                    List.of(0, 20, 40, 60),
                    40,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Score penalty (as a percentage) applied when the current live price has broken
     * through a GEX wall — i.e. price > dominant call-wall strike or price < dominant
     * put-wall strike.  A breached wall means gamma protection is no longer between
     * the short strike and current price.
     * 0 = disabled (ignore wall alignment entirely).
     */
    public static final TuningKnobDefinition<Integer> GEX_WALL_OUTSIDE_PENALTY =
            TuningKnobDefinition.intKnob(
                    "score-symbols-gex",
                    "gexWallOutsidePenalty",
                    "Score penalty (%) when live price has broken through a GEX wall (0 = disabled)",
                    List.of(0, 15, 25, 40),
                    25,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Minimum IV rank (0-100) required when the macro environment is high-VIX (>= 66th pct).
     * Symbols below this floor in a high-VIX regime are penalized — thin underlying IV in a
     * stressed macro environment signals poor premium-to-risk.
     * 0 = disabled (no IVR floor check).
     */
    public static final TuningKnobDefinition<Integer> HIGH_VIX_IVR_FLOOR =
            TuningKnobDefinition.intKnob(
                    "score-symbols-gex",
                    "highVixIvrFloor",
                    "Min IV rank required per symbol when macro VIX >= 66th pct. 0 = disabled.",
                    List.of(0, 15, 20, 30),
                    20,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Score penalty (%) applied to symbols that fail the HIGH_VIX_IVR_FLOOR check.
     * E.g. 30 means the symbol's GEX score is reduced by 30% when it has low IVR in a high-VIX regime.
     */
    public static final TuningKnobDefinition<Integer> HIGH_VIX_IVR_PENALTY =
            TuningKnobDefinition.intKnob(
                    "score-symbols-gex",
                    "highVixIvrPenalty",
                    "Score penalty (%) for low-IVR symbols in a high-VIX regime (see highVixIvrFloor)",
                    List.of(0, 20, 30, 40),
                    30,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );
}
