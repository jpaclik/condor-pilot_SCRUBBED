package com.jep.condors.gex.search.stage.buildspreads;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.ai.AiTradeAdvisorService;
import com.jep.condors.ai.dto.AiCandidateSnapshot;
import com.jep.condors.ai.dto.AiExplanation;
import com.jep.condors.analytics.snapshot.CandidateSource;
import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.candidate.watch.WatcherGuards;
import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.data.MaxPainCalculator;
import com.jep.condors.gex.ivr.IvrEnvironmentClassifier;
import com.jep.condors.gex.ivr.IvrEnvironmentClassifier.IvrEnvironment;
import com.jep.condors.gex.entry.regime.RegimeDecision;
import com.jep.condors.gex.entry.regime.RegimeFilterV1;
import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.open.GexWatchlistScorer.GexSymbolRank;
import com.jep.condors.gex.open.PlacementMode;
import com.jep.condors.gex.open.PlacementModeDecision;
import com.jep.condors.gex.open.PlacementModeService;
import com.jep.condors.gex.open.SpreadTypeDecider;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import com.jep.condors.gex.open.DebitVerticalBuilder;
import com.jep.condors.gex.open.DebitActivationPolicy;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.condors.gex.search.SingleSpreadRankedResult;
import com.jep.condors.gex.search.SpreadScoringService;
import com.jep.condors.gex.search.WatchlistPositionFilter;
import com.jep.condors.gex.search.SpreadWidthPolicy;
import com.jep.condors.gex.search.StrategyDecisionEngine;
import com.jep.condors.gex.search.StrategyDecisionResult;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.gex.search.stage.SearchLedger;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.visual.CandidateGexChartService;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class BuildSpreadCandidates extends AbstractSearchStage implements KnobProvider {

    private final SpreadWidthPolicy spreadWidthPolicy;
    private final SpreadScoringService spreadScoringService;
    private final StrategyDecisionEngine strategyDecisionEngine;
    private final RegimeFilterV1 regimeFilter;

    private final CandidateSpreadBuilder candidateSpreadBuilder;
    private final SpreadStructureFilter spreadStructureFilter;
    private final PlacementRanker placementRanker;
    private final FinalSpreadSelector finalSpreadSelector;

    private final DebitVerticalBuilder debitVerticalBuilder;
    private final DebitActivationPolicy debitActivationPolicy;
    private final SpreadTypeDecider debitDecider = new SpreadTypeDecider();

    private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;
    private final CandidateGexChartService candidateGexChartService;

    private final AiTradeAdvisorService aiTradeAdvisorService;
    private final WatcherGuards watcherGuards;
    private final EconCalendarService econCalendarService;
    private static final int MAX_AI_EXPLANATIONS_PER_RUN = 5;

    @Override
    public String stageKey() {
        return "build-spread-candidates";
    }
    
	@Override
	public String stageTitle() {
		return "Build Spread Candidates";
	}

	@Override
	public int stageOrder() {
		return 5;
	}

    @Override
    protected void executeStage(SearchLedger ledger, StageResult stageResult) throws Exception {

        ledger.setRankedSpreads(null);

        SearchKnobs knobs = ledger.getKnobs();
        double minSpreadWidth    = knobs.get(BuildSpreadKnobs.MIN_SPREAD_WIDTH);
        double minCreditPerWidth = knobs.get(BuildSpreadKnobs.MIN_CREDIT_PER_WIDTH);
        double minAbsoluteCredit = knobs.get(BuildSpreadKnobs.MIN_ABSOLUTE_CREDIT);
        double minOtmPct = knobs.get(BuildSpreadKnobs.MIN_OTM_PCT);
        double minPriceToWallPct = knobs.get(BuildSpreadKnobs.MIN_PRICE_TO_WALL_PCT);
        double minShortTheta = knobs.get(BuildSpreadKnobs.MIN_SHORT_THETA);
        double minThetaVegaRatio = knobs.get(BuildSpreadKnobs.MIN_THETA_VEGA_RATIO);
        double maxShortDelta = knobs.get(BuildSpreadKnobs.MAX_SHORT_DELTA);
        double structureWeight = knobs.get(BuildSpreadKnobs.STRUCTURE_WEIGHT);
        double econWeight = knobs.get(BuildSpreadKnobs.ECON_WEIGHT);
        double gexWeight = knobs.get(BuildSpreadKnobs.GEX_WEIGHT);
        double techWeight = knobs.get(BuildSpreadKnobs.TECH_WEIGHT);
        double highVixUnanchoredPenalty = knobs.get(BuildSpreadKnobs.HIGH_VIX_UNANCHORED_PENALTY);
        double lowIvrPenalty            = knobs.get(BuildSpreadKnobs.LOW_IVR_PENALTY);
        double adverseGexBiasPenalty           = knobs.get(BuildSpreadKnobs.ADVERSE_GEX_BIAS_PENALTY);
        double callBullishGexExtraPenalty      = knobs.get(BuildSpreadKnobs.CALL_BULLISH_GEX_EXTRA_PENALTY);
        double putBullishWeakCallWallPenalty   = knobs.get(BuildSpreadKnobs.PUT_BULLISH_WEAK_CALL_WALL_PENALTY);
        double weakCallWallThreshold           = knobs.get(BuildSpreadKnobs.WEAK_CALL_WALL_THRESHOLD);
        boolean ivrEnvironmentGateEnabled = knobs.get(BuildSpreadKnobs.IVR_ENVIRONMENT_GATE) >= 1.0;
        boolean debitModeEnabled = knobs.get(BuildSpreadKnobs.DEBIT_MODE_ENABLED) >= 1.0;
        boolean paperAccount = ledger.getAccountContext() != null && ledger.getAccountContext().isPaperMoney();

        boolean isHighVixRegime = ledger.getMarketRegimeDecision() != null
                && ledger.getMarketRegimeDecision().vixPercentile() != null
                && ledger.getMarketRegimeDecision().vixPercentile() >= 0.66;
        double weightTotal = structureWeight + econWeight + gexWeight + techWeight;
        if (weightTotal > 0.0) {
            structureWeight /= weightTotal;
            econWeight      /= weightTotal;
            gexWeight       /= weightTotal;
            techWeight      /= weightTotal;
        } else {
            log.warn("BLEND_WEIGHTS: all weights are zero — blendedScore will be 0.0 for all candidates");
        }
        log.debug("BLEND_WEIGHTS struct={} econ={} gex={} tech={}", structureWeight, econWeight, gexWeight, techWeight);
        int maxSpreadsPerSymbol = knobs.get(BuildSpreadKnobs.MAX_SPREADS_PER_SYMBOL);
        String knobJson = toKnobJson(knobs.getResolvedSnapshot());

        WatcherGuards.TradingWindow currentWindow = watcherGuards.getCurrentWindow();
        String tradingWindowStr = currentWindow == WatcherGuards.TradingWindow.NONE ? null : currentWindow.name();

        // Macro event proximity — Option A (OTM lift) + Option B (score haircut)
        // Bypassed for ECON_* profiles: proximity to an event is why the search is running,
        // not a reason to suppress candidates.
        boolean macroPenaltyEnabled = knobs.get(BuildSpreadKnobs.MACRO_PROXIMITY_PENALTY_ENABLED) >= 1.0;

        long daysUntilCpi  = econCalendarService.daysUntilNext("CPI");
        long daysUntilFomc = econCalendarService.daysUntilNext("FOMC");
        long daysUntilEvent = Math.min(
                daysUntilCpi  >= 0 ? daysUntilCpi  : Long.MAX_VALUE,
                daysUntilFomc >= 0 ? daysUntilFomc : Long.MAX_VALUE);
        if (daysUntilEvent == Long.MAX_VALUE) daysUntilEvent = -1;

        double eventOtmLift = macroPenaltyEnabled && daysUntilEvent >= 0 && daysUntilEvent <= 3 ? 2.5
                            : macroPenaltyEnabled && daysUntilEvent <= 7  ? 1.5
                            : macroPenaltyEnabled && daysUntilEvent <= 10 ? 0.5 : 0.0;
        double macroProximityMult = macroPenaltyEnabled && daysUntilEvent >= 0 && daysUntilEvent <= 3 ? 0.88
                                  : macroPenaltyEnabled && daysUntilEvent <= 7  ? 0.93
                                  : macroPenaltyEnabled && daysUntilEvent <= 10 ? 0.97 : 1.0;
        double effectiveMinOtmPct = minOtmPct + eventOtmLift;

        if (!macroPenaltyEnabled) {
            log.info("MACRO_EVENT_GATE bypassed by profile knob (ECON window) daysUntilEvent={} (CPI={} FOMC={})",
                    daysUntilEvent, daysUntilCpi, daysUntilFomc);
        } else if (eventOtmLift > 0.0) {
            log.info("MACRO_EVENT_GATE daysUntilEvent={} (CPI={} FOMC={}) otmLift=+{}% macroMult={} effectiveMinOtm={}%",
                    daysUntilEvent, daysUntilCpi, daysUntilFomc,
                    eventOtmLift, macroProximityMult, effectiveMinOtmPct);
        }

        // IVR environment gate — suppress all candidates when broad market vol is too cheap for credit selling
        if (ivrEnvironmentGateEnabled && !ledger.getIvrBySymbol().isEmpty()) {
            IvrEnvironment ivrEnv = IvrEnvironmentClassifier.classify(ledger.getIvrBySymbol().values());
            log.info("IVR_ENV_GATE: env={} median={} symbols={} gate={}",
                    ivrEnv.bucket(),
                    String.format("%.2f", ivrEnv.median()),
                    ivrEnv.symbolCount(),
                    ivrEnv.isLow() ? "BLOCKED" : "OPEN");
            if (ivrEnv.isLow()) {
                ledger.setRankedSpreads(List.of());
                String summary = String.format(
                        "IVR_ENV_GATE BLOCKED — ivrEnv=LOW median=%.2f symbols=%d — entries suppressed",
                        ivrEnv.median(), ivrEnv.symbolCount());
                stageResult.setSummary(summary);
                buildOneLineLog(stageResult, stageKey(), summary);
                return;
            }
        }

        List<SingleSpreadRankedResult> results = new ArrayList<>();

        for (GexSymbolRank rank : ledger.getFilteredGexSymbols()) {

            String symbol = rank.getSymbol();

            Double spotObj = ledger.getUnderlyingPrices().get(symbol);
            if (spotObj == null) continue;

            double spot = spotObj;
            double ivRank = ledger.getIvrBySymbol().getOrDefault(symbol, 0.0);
            double iv30   = ledger.getIv30BySymbol().getOrDefault(symbol, 0.0);
            double hv30   = ledger.getHv30BySymbol().getOrDefault(symbol, 0.0);

            GexContext gex = ledger.getGexBySymbol().get(symbol);
            if (gex == null) continue;

            List<GexCluster> putClusters = ledger.getPutClustersBySymbol().getOrDefault(symbol, List.of());
            List<GexCluster> callClusters = ledger.getCallClustersBySymbol().getOrDefault(symbol, List.of());

            OptionChainsResponse chains = ledger.getOptionChainsBySymbol().get(symbol);
            if (chains == null) continue;

            // Max-pain pin for this symbol+expiry (OI-weighted) — captured per entry snapshot as an ML feature.
            Double maxPainStrike = MaxPainCalculator.strike(
                    chains.getOptions() != null ? chains.getOptions().getOption() : null);

            List<ScoredSpread> rawCandidates =
                    candidateSpreadBuilder.build(symbol, ledger.getExpirationDate(), chains, spot);

            if (rawCandidates.isEmpty()) continue;

            rawCandidates = spreadStructureFilter.enforceWidthCredit(rawCandidates, minAbsoluteCredit, minCreditPerWidth, minSpreadWidth);
            rawCandidates = spreadStructureFilter.enforceOtmFilter(rawCandidates, spot, effectiveMinOtmPct);
            rawCandidates = spreadStructureFilter.enforceGreeksFilter(rawCandidates, minShortTheta, minThetaVegaRatio);
            rawCandidates = spreadStructureFilter.enforceShortDeltaFilter(rawCandidates, maxShortDelta);

            if (rawCandidates.isEmpty()) continue;

            spreadScoringService.scoreEconomicGreeksComposite(
                    rawCandidates,
                    spot,
                    0.40f, 0.25f, 0.10f, 0.15f, 0.10f,
                    ledger.getDte(),
                    ivRank,
                    iv30,
                    hv30
            );

            boolean icAllowed = ledger.getMarketRegimeDecision() != null
                    && ledger.getMarketRegimeDecision().allowIronCondors();

            StrategyDecisionResult decision =
                    strategyDecisionEngine.decide(
                            symbol, spot, (int) ledger.getDte(), ivRank,
                            gex.signedTotalGex(), putClusters, callClusters, rawCandidates,
                            icAllowed
                    );

            TechnicalRegimeSnapshot tech = decision.technicalRegime();

            ledger.getTechSnapshotBySymbol().put(symbol, tech);

            if (tech.dataWarning()) {
                ledger.getTechDataWarningSymbols().add(symbol);
            }

            RegimeDecision regimeDecision =
                    regimeFilter.evaluate(symbol, tech.atrBucket(), spot, tech.sma30(), tech.sma200());

            if (!regimeDecision.allowEntry()) continue;

            double expectedMove = estimateExpectedMove(spot, ivRank, ledger.getDte());
            double width = spreadWidthPolicy.decideWidth(spot);
            log.debug("EM calc: symbol={} spot={} ivRank={} dte={} expectedMove={}",
                    symbol, spot, ivRank, ledger.getDte(), expectedMove);

            // Always evaluate BOTH sides; track top spread per side for IC emission
            List<SpreadDecision> sides = List.of(
                    SpreadDecision.PUT_VERTICAL,
                    SpreadDecision.CALL_VERTICAL
            );
            ScoredSpread bestIcPut  = null;
            ScoredSpread bestIcCall = null;
            
            for (SpreadDecision side : sides) {

                if (ledger.getMarketRegimeDecision() != null
                        && !ledger.getMarketRegimeDecision().allows(side)) {
                    log.debug("REGIME_GATE_BLOCK symbol={} side={} regime={}",
                            symbol, side, ledger.getMarketRegimeDecision().regimeLabel());
                    continue;
                }

            	Double wallStrike = side == SpreadDecision.PUT_VERTICAL
            	        ? gex.dominantPutStrike()
            	        : gex.dominantCallStrike();

            	double sideWallConfidence = side == SpreadDecision.PUT_VERTICAL
                        ? gex.putWallConfidence()
                        : gex.callWallConfidence();

            	boolean crossType = false;
            	if (wallStrike == null) {
            	    Double fallback = side == SpreadDecision.PUT_VERTICAL
            	            ? gex.fallbackPutWall()
            	            : gex.fallbackCallWall();
            	    double fallbackConf = side == SpreadDecision.PUT_VERTICAL
            	            ? gex.fallbackPutConf()
            	            : gex.fallbackCallConf();
            	    if (fallback != null) {
            	        wallStrike = fallback;
            	        sideWallConfidence = fallbackConf;
            	        crossType = true;
            	    }
            	}

            	boolean noWall = (wallStrike == null);

            	log.info("GEX_WALL_STATUS symbol={} side={} wallStrike={} wallConf={} putConf={} callConf={} noWall={} crossType={}",
            	        symbol,
            	        side,
            	        wallStrike != null ? String.format("%.1f", wallStrike) : "NONE",
            	        String.format("%.2f", sideWallConfidence),
            	        String.format("%.2f", gex.putWallConfidence()),
            	        String.format("%.2f", gex.callWallConfidence()),
            	        noWall,
            	        crossType);

            	// Block candidates where price is already too close to the wall.
            	// A thin price-to-wall gap means the wall offers almost no buffer before being breached.
            	// Skip for cross-type walls: the fallback is from the wrong side, so the directional
            	// gap formula doesn't apply and would produce a meaningless (often negative) result.
            	if (!noWall && !crossType && minPriceToWallPct > 0.0 && wallStrike != null) {
            	    double priceToWallPct = side == SpreadDecision.PUT_VERTICAL
            	            ? (spot - wallStrike) / spot       // put wall is below price
            	            : (wallStrike - spot) / spot;      // call wall is above price
            	    if (priceToWallPct < minPriceToWallPct) {
            	        log.info("WALL_TOO_CLOSE symbol={} side={} spot={} wallStrike={} gap={}% threshold={}% — skipping",
            	                symbol, side,
            	                String.format("%.2f", spot),
            	                String.format("%.1f", wallStrike),
            	                String.format("%.2f", priceToWallPct * 100),
            	                String.format("%.2f", minPriceToWallPct * 100));
            	        continue;
            	    }
            	}

                // Geometric fallback: if the wall is behind every candidate of this side
                // (put wall below all viable short strikes, or call wall above all),
                // GexSuggestionService would filter every spread in ANCHORED mode
                // (rawDistance < 0). Override to no-wall to use the ATR containment path.
                // Example: AMZN put wall at 150 with all short strikes at 160–195.
                if (!noWall && wallStrike != null) {
                    boolean hasViable = false;
                    boolean allBehind = true;
                    for (ScoredSpread s : rawCandidates) {
                        if (s == null || s.getShortLeg() == null) continue;
                        String ot = s.getShortLeg().getOptionType();
                        boolean sPut  = "PUT".equalsIgnoreCase(ot);
                        boolean sCall = "CALL".equalsIgnoreCase(ot);
                        if (side == SpreadDecision.PUT_VERTICAL  && !sPut)  continue;
                        if (side == SpreadDecision.CALL_VERTICAL && !sCall) continue;
                        hasViable = true;
                        double ss = (double) s.getShortLeg().getStrike();
                        boolean behind = side == SpreadDecision.PUT_VERTICAL
                                ? wallStrike < ss   // put wall below short → no containment
                                : wallStrike > ss;  // call wall above short → no containment
                        if (!behind) { allBehind = false; break; }
                    }
                    if (hasViable && allBehind) {
                        log.info("WALL_BEHIND_ALL symbol={} side={} wallStrike={} — wall provides no containment for any candidate; using ATR path",
                                symbol, side, String.format("%.1f", wallStrike));
                        noWall = true;
                        wallStrike = null;
                        sideWallConfidence = 0.0;
                    }
                }

                List<ScoredSpread> sideCandidates = new ArrayList<>();

                for (ScoredSpread s : rawCandidates) {

                    if (s == null || s.getShortLeg() == null) {
                        continue;
                    }

                    String optionType = s.getShortLeg().getOptionType();

                    boolean isPut = "PUT".equalsIgnoreCase(optionType);
                    boolean isCall = "CALL".equalsIgnoreCase(optionType);

                    if (side == SpreadDecision.PUT_VERTICAL && !isPut) {
                        continue;
                    }

                    if (side == SpreadDecision.CALL_VERTICAL && !isCall) {
                        continue;
                    }

                    Double shortStrike = (double) s.getShortLeg().getStrike();

                    if (!noWall) {

                        // Directional: matches GexSuggestionService.containment() convention.
                        // Positive means the short leg is inside the wall (contained).
                        // Negative means the short leg is beyond the wall — treat as zero containment.
                        double directionalDistEm = side == SpreadDecision.PUT_VERTICAL
                                ? (wallStrike - shortStrike) / expectedMove   // put: wall above short = good
                                : (shortStrike - wallStrike) / expectedMove;  // call: wall below short = good

                        double containmentScore = directionalDistEm <= 0.0
                                ? 0.0
                                : Math.min(1.0, directionalDistEm / 0.5);

                        s.setWallStrike(wallStrike);
                        s.setExpectedMove(expectedMove);
                        s.setContainmentDistEm(directionalDistEm);
                        s.setContainmentScore(containmentScore);
                        s.setSideWallConfidence(sideWallConfidence);

                    } else {

                        // UNANCHORED setup only — ATR containment and synthetic wall confidence
                        // are applied AFTER placementRanker.rankCandidates() to prevent
                        // GexSuggestionService from overwriting them (it zeros containment
                        // for all no-wall spreads when wallStrike is null).
                        s.setWallStrike(null);
                        s.setExpectedMove(expectedMove);

                    }
                    
                    sideCandidates.add(s);   // ✅ CRITICAL
                }
                
                List<ScoredSpread> placementRanked =
                        placementRanker.rankCandidates(
                        		sideCandidates,
                                spot,
                                ledger.getDte(),
                                ivRank,
                                side,
                                sideWallConfidence,
                                wallStrike
                        );

                if (placementRanked.isEmpty()) {
                    if (!noWall && sideWallConfidence >= 0.30) {
                        log.info("WALL_GEOMETRY_MISS symbol={} side={} wallConf={} wallStrike={} spot={} — no viable placements inside wall",
                                symbol, side,
                                String.format("%.2f", sideWallConfidence),
                                wallStrike != null ? String.format("%.1f", wallStrike) : "NONE",
                                String.format("%.2f", spot));
                    }
                    continue;
                }

                List<ScoredSpread> chosen =
                        finalSpreadSelector.chooseTop(
                                placementRanked,
                                side,
                                maxSpreadsPerSymbol
                        );

                if (chosen.isEmpty()) continue;

                // Skip snapshot + result if an open position already exists for this symbol/expiry/side.
                // Uses the same positions map loaded by stage 4 — no extra DB call.
                String normalizedSide = WatchlistPositionFilter.normalizeSide(side.name());
                java.util.Map<String, java.util.Set<String>> symbolPositions =
                        ledger.getExistingPositions() != null ? ledger.getExistingPositions().get(symbol) : null;
                if (symbolPositions != null) {
                    java.util.Set<String> openExpiries = symbolPositions.getOrDefault(normalizedSide, java.util.Set.of());
                    if (openExpiries.contains(ledger.getExpirationDateLdt().toString())) {
                        log.debug("SNAPSHOT_SKIP_OPEN_POSITION symbol={} expiry={} side={}", symbol, ledger.getExpirationDateLdt(), side);
                        continue;
                    }
                }

                // For no-wall: apply ATR containment and synthetic wall confidence now,
                // after GexSuggestionService has finished mutating the spreads.
                if (noWall) {
                    double atr14 = tech.atr14();
                    boolean atrValid = Double.isFinite(atr14) && atr14 > 0.0 && ledger.getDte() > 0;
                    double atrEm = atrValid ? atr14 * Math.sqrt((double) ledger.getDte() / 14.0) : 0.0;
                    double syntheticWallConf = computeSyntheticWallConf(gex, side);
                    for (ScoredSpread sp : chosen) {
                        Double atrDistEm = null;
                        double atrContainment = 0.0;
                        if (atrValid) {
                            double ss = sp.getShortLeg().getStrike();
                            double dist = side == SpreadDecision.PUT_VERTICAL
                                    ? (spot - ss) / atrEm
                                    : (ss - spot) / atrEm;
                            // Cap at 0.6 — ATR containment is less reliable than a GEX wall
                            atrContainment = Math.min(0.6, Math.max(0.0, dist / 1.5));
                            atrDistEm = dist;
                        }
                        sp.setContainmentDistEm(atrDistEm);
                        sp.setContainmentScore(atrContainment);
                        sp.setSideWallConfidence(syntheticWallConf);
                    }
                }

                // Track best per side for potential IC row
                if (icAllowed) {
                    if (side == SpreadDecision.PUT_VERTICAL  && bestIcPut  == null) bestIcPut  = chosen.get(0);
                    if (side == SpreadDecision.CALL_VERTICAL && bestIcCall == null) bestIcCall = chosen.get(0);
                }

                for (ScoredSpread spread : chosen) {

                	double economicScore = safe01(spread.getScoreComposite());

                	double structureScore = safe01(
                	        spread.getPolicyScore() != null ? spread.getPolicyScore() : 0.0
                	);
                	if (spread.getPolicyScore() == null) {
                	    log.warn("NULL policyScore for {}", symbol);
                	}
                	
                	double gexContainment = spread.getContainmentScore()    != null ? spread.getContainmentScore()    : 0.0;
                	double gexWallConf    = spread.getSideWallConfidence() != null ? spread.getSideWallConfidence() : 0.0;
                	double gexAlignment   = spread.getShortLegGexScore()   != null ? spread.getShortLegGexScore()   : 0.0;
                	double gexRisk        = (0.50 * gexContainment) + (0.30 * gexWallConf) + (0.20 * gexAlignment);

                	double momentumScore = computeMomentumAlignmentScore(side, tech);
                	double blendedScore = safe01(
                	        structureWeight * structureScore
                	                + econWeight * economicScore
                	                + gexWeight  * gexRisk
                	                + techWeight * momentumScore
                	);

                    Double shortDelta = null;

                    if (spread.getShortLeg() != null
                            && spread.getShortLeg().getGreeks() != null) {

                        shortDelta =
                                (double) spread.getShortLeg()
                                        .getGreeks()
                                        .getDelta();
                    }

                    PlacementMode mode = spread.getPlacementMode() == null
                            ? PlacementMode.UNANCHORED
                            : spread.getPlacementMode();

                	// UNANCHORED spreads lack GEX wall backing; in a high-VIX regime that
                	// structural gap is more consequential — apply an additional penalty.
                	if (isHighVixRegime && mode == PlacementMode.UNANCHORED && highVixUnanchoredPenalty < 1.0) {
                	    blendedScore = safe01(blendedScore * highVixUnanchoredPenalty);
                	    log.debug("HIGH_VIX_UNANCHORED_PENALTY: {} side={} blended->{}",
                	            symbol, side, String.format("%.3f", blendedScore));
                	}

                	double trendAlignMult = computeTrendAlignmentMultiplier(side, tech);
                	if (trendAlignMult < 1.0) {
                	    blendedScore = safe01(blendedScore * trendAlignMult);
                	    log.debug("TREND_ALIGN_PENALTY: {} side={} sma={} adx={} mult={} blended->{}",
                	            symbol, side, tech.smaRegime(), tech.adxBucket(),
                	            String.format("%.2f", trendAlignMult),
                	            String.format("%.3f", blendedScore));
                	}

                	if (macroProximityMult < 1.0) {
                	    blendedScore = safe01(blendedScore * macroProximityMult);
                	    log.debug("MACRO_PROXIMITY_PENALTY: {} side={} daysUntilEvent={} mult={} blended->{}",
                	            symbol, side, daysUntilEvent,
                	            String.format("%.2f", macroProximityMult),
                	            String.format("%.3f", blendedScore));
                	}

                	// IVR regime penalty: thin premium + elevated vega risk when vol is cheap
                	if (lowIvrPenalty < 1.0 && "LOW".equals(tech.ivrBucket())) {
                	    blendedScore = safe01(blendedScore * lowIvrPenalty);
                	    log.debug("LOW_IVR_PENALTY: {} side={} ivrBucket={} mult={} blended->{}",
                	            symbol, side, tech.ivrBucket(),
                	            String.format("%.2f", lowIvrPenalty),
                	            String.format("%.3f", blendedScore));
                	}

                	// GEX directional alignment penalty: market gamma pressure is pushing
                	// price toward the short strike (BULLISH GEX vs call spread; BEARISH vs put)
                	GexBias gexBias = gex.bias();
                	boolean adverseGexBias =
                	        (side == SpreadDecision.CALL_VERTICAL && gexBias == GexBias.BULLISH) ||
                	        (side == SpreadDecision.PUT_VERTICAL  && gexBias == GexBias.BEARISH);
                	if (adverseGexBiasPenalty < 1.0 && adverseGexBias) {
                	    blendedScore = safe01(blendedScore * adverseGexBiasPenalty);
                	    log.debug("ADVERSE_GEX_BIAS_PENALTY: {} side={} gexBias={} mult={} blended->{}",
                	            symbol, side, gexBias,
                	            String.format("%.2f", adverseGexBiasPenalty),
                	            String.format("%.3f", blendedScore));
                	}

                	if (callBullishGexExtraPenalty < 1.0
                	        && side == SpreadDecision.CALL_VERTICAL
                	        && gexBias == GexBias.BULLISH) {
                	    blendedScore = safe01(blendedScore * callBullishGexExtraPenalty);
                	    log.info("CALL_BULLISH_EXTRA_PENALTY: {} mult={} blended->{}",
                	            symbol,
                	            String.format("%.2f", callBullishGexExtraPenalty),
                	            String.format("%.3f", blendedScore));
                	}

                	// Weak call wall penalty for PUT+BULLISH: data (2026-06-13, n=6) shows 50% stop for
                	// weak call wall (0 < conf < 0.5) vs 14% for strong wall. Candidates with callConf=0
                	// are hard-blocked upstream by G5 (FilterRegimeConflicts); this fires for the remainder.
                	if (putBullishWeakCallWallPenalty < 1.0
                	        && side == SpreadDecision.PUT_VERTICAL
                	        && gexBias == GexBias.BULLISH
                	        && gex.callWallConfidence() < weakCallWallThreshold) {
                	    blendedScore = safe01(blendedScore * putBullishWeakCallWallPenalty);
                	    log.info("PUT_BULLISH_WEAK_CALL_WALL_PENALTY: {} callConf={} threshold={} mult={} blended->{}",
                	            symbol,
                	            String.format("%.2f", gex.callWallConfidence()),
                	            String.format("%.2f", weakCallWallThreshold),
                	            String.format("%.2f", putBullishWeakCallWallPenalty),
                	            String.format("%.3f", blendedScore));
                	}

                    // PlacementRanker owns the real placement logic. This object is only used
                    // to read mode.name() and policyVersion for the snapshot record.
                    PlacementModeDecision placementDecision =
                            new PlacementModeDecision(
                                    mode,
                                    0.0,
                                    List.of("DUAL"),
                                    PlacementModeService.POLICY_VERSION
                            );
                    
                    Double raw = spread.getWallStrike();
                    Double snapshotWallStrike = (raw != null && Double.isFinite(raw)) ? raw : null;
                    Double snapshotExpectedMove = safeDouble(spread.getExpectedMove());
                    Double snapshotSideWallConfidence = safeDouble(spread.getSideWallConfidence());
                    // Gate containment geometry to null when no displayable wall exists — a non-null
                    // containmentScore against an internal low-confidence wall would contradict the
                    // ANCH=– display and mislead ML outcome correlation.
                    Double snapshotContainmentDistEm = snapshotWallStrike != null ? spread.getContainmentDistEm() : null;
                    Double snapshotContainmentScore = snapshotWallStrike != null ? safeDouble(spread.getContainmentScore()) : null;
                    Double snapshotPolicyScore = safeDouble(spread.getPolicyScore());
                    Double snapshotAlignScore = spread.getShortLegGexScore() != null ? spread.getShortLegGexScore() : null;
                    SpreadTypeDecider.Result spreadDecision = new SpreadTypeDecider.Result(side, "side", 0.0);
                    
                    EntryCandidateSnapshotEntity snapshot =
                            EntryCandidateSnapshotEntity.fromDecision(
                                    ledger.getSearchId().toString(),
                                    symbol,
                                    spreadDecision,
                                    spot,
                                    gex,
                                    decision,
                                    (int) ledger.getDte(),
                                    ledger.getExpirationDateLdt(),
                                    economicScore,
                                    structureScore,
                                    blendedScore,
                                    CandidateSource.MANUAL,
                                    width,
                                    side == SpreadDecision.PUT_VERTICAL ? shortDelta : null,
                                    side == SpreadDecision.PUT_VERTICAL ? null : shortDelta,
                                    placementDecision.mode().name(),
                                    placementDecision.policyVersion(),
                                    placementDecision.regimeStrength(),
                                    snapshotWallStrike,
                                    snapshotExpectedMove,
                                    snapshotSideWallConfidence,
                                    snapshotContainmentDistEm,
                                    snapshotContainmentScore,
                                    snapshotPolicyScore,
                                    snapshotAlignScore
                            );

                    snapshot.setUserId(ledger.getAccountContext().userId());
                    snapshot.setKnobSnapshot(knobJson);
                    snapshot.setTradingWindow(tradingWindowStr);
                    stampEventProximity(ledger, snapshot, symbol);
                    snapshot.setMaxPainStrike(maxPainStrike);
                    snapshot.setMaxPainAdversePullPct(
                            MaxPainCalculator.adversePullPct(spot, maxPainStrike, side == SpreadDecision.CALL_VERTICAL));

                    if (ledger.getMarketRegimeDecision() != null) {
                        var mrd = ledger.getMarketRegimeDecision();
                        snapshot.setMarketRegimeLabel(mrd.regimeLabel().name());
                        snapshot.setVixPercentileBucket(
                                EntryCandidateSnapshotEntity.toVixBucket(mrd.vixPercentile()));
                    }

                    EntryCandidateSnapshotEntity saved =
                            entryCandidateSnapshotRepository.save(snapshot);

                    candidateGexChartService.generateAndCache(
                            saved.getId(),
                            symbol,
                            ledger.getExpirationDateLdt().toString(),
                            spot,
                            spread
                    );

                    double shortLegAlignment = spread.getShortLegGexScore() != null
                            ? spread.getShortLegGexScore()
                            : 0.0;

                    results.add(
                            new SingleSpreadRankedResult(
                                    symbol,
                                    side.name(),
                                    spread,
                                    placementDecision.mode().name(),
                                    economicScore,
                                    structureScore,
                                    blendedScore,
                                    saved.getId(),
                                    side,
                                    (int) ledger.getDte(),
                                    ivRank,
                                    gex,
                                    shortLegAlignment
                            )
                    );
                }
            }

            // IC row: emit one combined candidate when regime allows ICs and both sides produced a top spread
            if (icAllowed && bestIcPut != null && bestIcCall != null) {

                double icEconomicScore = (safe01(bestIcPut.getScoreComposite()) + safe01(bestIcCall.getScoreComposite())) * 0.5;
                double icStructureScore = (safe01(bestIcPut.getPolicyScore() != null ? bestIcPut.getPolicyScore() : 0.0)
                                        + safe01(bestIcCall.getPolicyScore() != null ? bestIcCall.getPolicyScore() : 0.0)) * 0.5;
                double icGexRisk = (
                        0.50 * ((bestIcPut.getContainmentScore()    != null ? bestIcPut.getContainmentScore()    : 0.0) + (bestIcCall.getContainmentScore()    != null ? bestIcCall.getContainmentScore()    : 0.0)) +
                        0.30 * ((bestIcPut.getSideWallConfidence()  != null ? bestIcPut.getSideWallConfidence()  : 0.0) + (bestIcCall.getSideWallConfidence()  != null ? bestIcCall.getSideWallConfidence()  : 0.0)) +
                        0.20 * ((bestIcPut.getShortLegGexScore()    != null ? bestIcPut.getShortLegGexScore()    : 0.0) + (bestIcCall.getShortLegGexScore()    != null ? bestIcCall.getShortLegGexScore()    : 0.0))
                ) * 0.5;
                double icMomentumScore = (computeMomentumAlignmentScore(SpreadDecision.PUT_VERTICAL, tech)
                        + computeMomentumAlignmentScore(SpreadDecision.CALL_VERTICAL, tech)) * 0.5;
                double icBlendedScore = safe01(structureWeight * icStructureScore + econWeight * icEconomicScore
                        + gexWeight * icGexRisk + techWeight * icMomentumScore);
                        PlacementMode icPutMode  = bestIcPut.getPlacementMode()  == null ? PlacementMode.UNANCHORED : bestIcPut.getPlacementMode();
                        PlacementMode icCallMode = bestIcCall.getPlacementMode() == null ? PlacementMode.UNANCHORED : bestIcCall.getPlacementMode();
                        if (isHighVixRegime && highVixUnanchoredPenalty < 1.0
                                && (icPutMode == PlacementMode.UNANCHORED || icCallMode == PlacementMode.UNANCHORED)) {
                            icBlendedScore = safe01(icBlendedScore * highVixUnanchoredPenalty);
                            log.debug("HIGH_VIX_UNANCHORED_PENALTY: {} IC putMode={} callMode={} blended->{}",
                                    symbol, icPutMode, icCallMode, String.format("%.3f", icBlendedScore));
                        }
                        double icTrendMult = (computeTrendAlignmentMultiplier(SpreadDecision.PUT_VERTICAL, tech)
                                + computeTrendAlignmentMultiplier(SpreadDecision.CALL_VERTICAL, tech)) * 0.5;
                        if (icTrendMult < 1.0) {
                            icBlendedScore = safe01(icBlendedScore * icTrendMult);
                        }
                        if (macroProximityMult < 1.0) {
                            icBlendedScore = safe01(icBlendedScore * macroProximityMult);
                        }
                        if (lowIvrPenalty < 1.0 && "LOW".equals(tech.ivrBucket())) {
                            icBlendedScore = safe01(icBlendedScore * lowIvrPenalty);
                        }

                Double icPutDelta  = bestIcPut.getShortLeg()  != null && bestIcPut.getShortLeg().getGreeks()  != null
                        ? (double) bestIcPut.getShortLeg().getGreeks().getDelta()  : null;
                Double icCallDelta = bestIcCall.getShortLeg() != null && bestIcCall.getShortLeg().getGreeks() != null
                        ? (double) bestIcCall.getShortLeg().getGreeks().getDelta() : null;

                SpreadTypeDecider.Result icDecisionResult = new SpreadTypeDecider.Result(
                        SpreadDecision.IRON_CONDOR,
                        String.format("IC: put@%.1f / call@%.1f", bestIcPut.getShortStrike(), bestIcCall.getShortStrike()),
                        (Math.abs(icPutDelta != null ? icPutDelta : 0.0) + Math.abs(icCallDelta != null ? icCallDelta : 0.0)) * 0.5,
                        icBlendedScore,
                        bestIcPut,
                        bestIcCall
                );

                EntryCandidateSnapshotEntity icSnapshot = EntryCandidateSnapshotEntity.fromDecision(
                        ledger.getSearchId().toString(),
                        symbol,
                        icDecisionResult,
                        spot,
                        gex,
                        decision,
                        (int) ledger.getDte(),
                        ledger.getExpirationDateLdt(),
                        icEconomicScore,
                        icStructureScore,
                        icBlendedScore,
                        CandidateSource.MANUAL,
                        width,
                        icPutDelta,
                        icCallDelta,
                        "IC_ANCHORED",
                        PlacementModeService.POLICY_VERSION,
                        null, null, null, null, null, null, null, null
                );

                icSnapshot.setUserId(ledger.getAccountContext().userId());
                icSnapshot.setKnobSnapshot(knobJson);
                icSnapshot.setTradingWindow(tradingWindowStr);
                stampEventProximity(ledger, icSnapshot, symbol);

                if (ledger.getMarketRegimeDecision() != null) {
                    var mrd = ledger.getMarketRegimeDecision();
                    icSnapshot.setMarketRegimeLabel(mrd.regimeLabel().name());
                    icSnapshot.setVixPercentileBucket(
                            EntryCandidateSnapshotEntity.toVixBucket(mrd.vixPercentile()));
                }

                EntryCandidateSnapshotEntity icSaved = entryCandidateSnapshotRepository.save(icSnapshot);

                log.info("IC_CANDIDATE symbol={} put@{} call@{} blended={}",
                        symbol,
                        String.format("%.1f", bestIcPut.getShortStrike()),
                        String.format("%.1f", bestIcCall.getShortStrike()),
                        String.format("%.3f", icBlendedScore));

                results.add(new SingleSpreadRankedResult(
                        symbol,
                        SpreadDecision.IRON_CONDOR.name(),
                        bestIcPut,
                        icDecisionResult.rationale,
                        icEconomicScore,
                        icStructureScore,
                        icBlendedScore,
                        icSaved.getId(),
                        SpreadDecision.IRON_CONDOR,
                        (int) ledger.getDte(),
                        ivRank,
                        gex,
                        0.0
                ));
            }

            // ---- DEBIT HYBRID ----
            // The directional-debit emission has moved to a dedicated pass after this credit loop
            // (see emitDebitCandidate). Keeping it out of the credit loop makes a debit reachable
            // even for symbols whose CREDIT candidates were filtered out above (e.g. a bearish
            // symbol with no viable credit spread). The credit logic above is unchanged.
        }

        // ---- DEBIT HYBRID pass (dark-launch; paper accounts only) ----
        // Runs independently of the credit loop so a directional debit can be emitted even when a
        // symbol's CREDIT candidates were filtered out (e.g. a bearish symbol with no viable credit
        // spread, which the credit loop skips via its empty-candidate `continue`). Credit emission
        // above is untouched; results are re-sorted below so ordering is identical regardless of
        // which pass added a row. DebitActivationPolicy.decide() enforces enabled + paper + bias.
        if (debitModeEnabled && paperAccount) {
            boolean icAllowed = ledger.getMarketRegimeDecision() != null
                    && ledger.getMarketRegimeDecision().allowIronCondors();
            for (GexSymbolRank rank : ledger.getFilteredGexSymbols()) {
                String symbol = rank.getSymbol();

                Double spotObj = ledger.getUnderlyingPrices().get(symbol);
                if (spotObj == null) continue;

                GexContext gex = ledger.getGexBySymbol().get(symbol);
                if (gex == null) continue;

                OptionChainsResponse chains = ledger.getOptionChainsBySymbol().get(symbol);
                if (chains == null) continue;

                SingleSpreadRankedResult debitRow = emitDebitCandidate(
                        ledger, symbol, spotObj, gex, chains,
                        ledger.getIvrBySymbol().getOrDefault(symbol, 0.0),
                        icAllowed, knobJson, tradingWindowStr);
                if (debitRow != null) {
                    results.add(debitRow);
                }
            }
        }

        results.sort(
                Comparator.comparingDouble(SingleSpreadRankedResult::normalizedComposite).reversed()
        );

        ledger.setRankedSpreads(results);

        long putCount  = results.stream().filter(r -> r.decision() == SpreadDecision.PUT_VERTICAL).count();
        long callCount = results.stream().filter(r -> r.decision() == SpreadDecision.CALL_VERTICAL).count();
        long icCount   = results.stream().filter(r -> r.decision() == SpreadDecision.IRON_CONDOR).count();
        stageResult.setSummary(String.format("%d candidates (%d put, %d call, %d IC)", results.size(), putCount, callCount, icCount));

 //       enrichTopCandidatesWithAi(results, ledger);	////////// AI API call disabled ////////////////
    }

    /**
     * Emit a directional DEBIT vertical for a symbol when the regime activates one
     * (BEARISH + call-credit blocked → PUT debit; BULLISH + put-credit blocked → CALL debit).
     *
     * Extracted from the credit loop and invoked from a dedicated pass so a debit is reachable
     * even when the symbol produced no surviving CREDIT candidates. Returns the ranked debit
     * result, or {@code null} if no debit activates or can be built. Paper-only is enforced by
     * {@link DebitActivationPolicy} (and the caller). Package-private for unit testing.
     *
     * The technical regime used for the snapshot is recomputed here with an empty candidate list;
     * {@link StrategyDecisionEngine#decide} derives the technical regime from symbol/spot/ivRank
     * only, so the snapshot is identical to what the credit path would have produced.
     */
    SingleSpreadRankedResult emitDebitCandidate(
            SearchLedger ledger,
            String symbol,
            double spot,
            GexContext gex,
            OptionChainsResponse chains,
            double ivRank,
            boolean icAllowed,
            String knobJson,
            String tradingWindowStr
    ) {
        boolean paperAccount = ledger.getAccountContext() != null && ledger.getAccountContext().isPaperMoney();
        var mrd = ledger.getMarketRegimeDecision();
        boolean putCreditAllowed  = mrd == null || mrd.allows(SpreadDecision.PUT_VERTICAL);
        boolean callCreditAllowed = mrd == null || mrd.allows(SpreadDecision.CALL_VERTICAL);

        DebitActivationPolicy.DebitActivation act = debitActivationPolicy.decide(
                true, paperAccount, gex.bias(), putCreditAllowed, callCreditAllowed);
        if (!act.emit()) return null;

        List<Option> chainOptions = chains.getOptions() != null ? chains.getOptions().getOption() : null;
        ScoredSpread debit = chainOptions == null ? null
                : debitVerticalBuilder.build(chainOptions, act.isCall(), spot);
        if (debit == null) return null;

        // Technical regime is independent of credit candidates, so an empty list is fine here.
        StrategyDecisionResult decision = strategyDecisionEngine.decide(
                symbol, spot, (int) ledger.getDte(), ivRank,
                gex.signedTotalGex(),
                ledger.getPutClustersBySymbol().getOrDefault(symbol, List.of()),
                ledger.getCallClustersBySymbol().getOrDefault(symbol, List.of()),
                List.of(),
                icAllowed);

        SpreadDecision debitSide = act.isCall() ? SpreadDecision.CALL_VERTICAL : SpreadDecision.PUT_VERTICAL;
        double debitWidth = Math.abs(debit.getShortLeg().getStrike() - debit.getLongLeg().getStrike());
        double biasStrength = act.isCall() ? gex.callWallConfidence() : gex.putWallConfidence();
        // Expected return on risk: unbounded and may be negative, so no safe01 clamp here.
        double debitScore = debitDecider.scoreDebitVertical(debit, biasStrength, gex.signedTotalGex(), debitWidth);
        Double debitShortDelta = debit.getShortLeg().getGreeks() != null
                ? (double) debit.getShortLeg().getGreeks().getDelta() : null;

        SpreadTypeDecider.Result debitResult = new SpreadTypeDecider.Result(
                debitSide,
                String.format("DEBIT %s @sold=%.1f / bought=%.1f (score=%.3f)",
                        act.positionType(), debit.getShortLeg().getStrike(),
                        debit.getLongLeg().getStrike(), debitScore),
                debitShortDelta != null ? Math.abs(debitShortDelta) : 0.0,
                debitScore,
                act.isCall() ? null : debit,
                act.isCall() ? debit : null
        );

        // Credit-specific containment/placement fields are null for a directional debit.
        EntryCandidateSnapshotEntity debitSnapshot = EntryCandidateSnapshotEntity.fromDecision(
                ledger.getSearchId().toString(),
                symbol,
                debitResult,
                spot,
                gex,
                decision,
                (int) ledger.getDte(),
                ledger.getExpirationDateLdt(),
                debitScore,   // economicScore
                0.0,          // structureScore (n/a for debit)
                debitScore,   // blendedScore
                CandidateSource.MANUAL,
                debitWidth,
                act.isCall() ? null : debitShortDelta,   // entry short put delta (put debit)
                act.isCall() ? debitShortDelta : null,   // entry short call delta (call debit)
                "DEBIT",
                PlacementModeService.POLICY_VERSION,
                null, null, null, null, null, null, null, null
        );
        // Mark as a debit position type (free-form string column).
        debitSnapshot.setPositionType(act.positionType());
        // Capture the bought (near-ATM) leg delta for debit ML features.
        if (debit.getLongLeg().getGreeks() != null) {
            debitSnapshot.setEntryLongLegDelta((double) debit.getLongLeg().getGreeks().getDelta());
        }
        debitSnapshot.setUserId(ledger.getAccountContext().userId());
        debitSnapshot.setKnobSnapshot(knobJson);
        debitSnapshot.setTradingWindow(tradingWindowStr);
        stampEventProximity(ledger, debitSnapshot, symbol);
        if (mrd != null) {
            debitSnapshot.setMarketRegimeLabel(mrd.regimeLabel().name());
            debitSnapshot.setVixPercentileBucket(
                    EntryCandidateSnapshotEntity.toVixBucket(mrd.vixPercentile()));
        }

        EntryCandidateSnapshotEntity debitSaved = entryCandidateSnapshotRepository.save(debitSnapshot);

        log.info("DEBIT_CANDIDATE symbol={} type={} sold@{} bought@{} width={} score={}",
                symbol, act.positionType(),
                String.format("%.1f", debit.getShortLeg().getStrike()),
                String.format("%.1f", debit.getLongLeg().getStrike()),
                String.format("%.1f", debitWidth),
                String.format("%.3f", debitScore));

        return new SingleSpreadRankedResult(
                symbol,
                debitSide.name(),
                debit,
                debitResult.rationale,
                debitScore,
                0.0,
                debitScore,
                debitSaved.getId(),
                debitSide,
                (int) ledger.getDte(),
                ivRank,
                gex,
                0.0,
                true   // <-- DEBIT marker
        );
    }

    /**
     * Synthetic wall confidence for no-wall symbols.
     * Blends IV skew and OI ratio signals; capped at 0.5 to stay below GEX-anchored levels.
     *
     * PUT spread: put skew > 1 and put OI dominance both signal downside hedging pressure.
     * CALL spread: call skew and call OI dominance signal upside pressure.
     */
    private double computeSyntheticWallConf(GexContext gex, SpreadDecision side) {
        double ivSkewConf = 0.0;
        if (gex.putCallIvSkew() != null && Double.isFinite(gex.putCallIvSkew())) {
            double skew   = gex.putCallIvSkew();
            double signal = side == SpreadDecision.PUT_VERTICAL
                    ? Math.max(0.0, skew - 1.0)
                    : Math.max(0.0, (1.0 / skew) - 1.0);
            ivSkewConf = Math.min(1.0, signal / 0.5);
        }
        double oiRatioConf = 0.0;
        if (gex.putCallOiRatio() != null && Double.isFinite(gex.putCallOiRatio())) {
            double ratio  = gex.putCallOiRatio();
            double signal = side == SpreadDecision.PUT_VERTICAL
                    ? Math.max(0.0, ratio - 1.0)
                    : Math.max(0.0, (1.0 / ratio) - 1.0);
            oiRatioConf = Math.min(1.0, signal / 1.0);
        }
        return Math.min(0.5, 0.5 * ivSkewConf + 0.5 * oiRatioConf);
    }

    private double estimateExpectedMove(double spot, double ivRank, long dte) {

        // --- Step 1: convert IVR → proxy IV ---
        // IVR ~ percentile → map to usable IV range
        double iv = 0.20 + (ivRank * 0.25); 
        // IV range: 20% → 45%

        // --- Step 2: time scaling (compressed vs standard) ---
        double timeFactor = Math.sqrt(dte / 365.0);

        // --- Step 3: base EM ---
        double em = spot * iv * timeFactor;

        // --- Step 4: compress EM for containment scoring ---
        // This is CRITICAL: prevents distEm collapse
        double compressionFactor = 0.5;

        return em * compressionFactor;
    }
    
    private Double safeDouble(Double v) {
        if (v == null || !Double.isFinite(v)) {
            return 0.0;
        }
        return v;
    }

    /**
     * Stamp normalized earnings and ex-dividend proximity onto the entry snapshot from the search-time
     * event maps ({@code -1}=today, {@code 0}=none, {@code >0}=days out). Populates {@code daysToEarnings}/
     * {@code daysToDividend} (normalized) and the {@code within14Days} flags so event-effect studies on
     * outcomes have real data instead of the previous hardcoded stubs.
     */
    private static void stampEventProximity(SearchLedger ledger, EntryCandidateSnapshotEntity snapshot, String symbol) {
        var earningsMap = ledger.getEarningsBySymbol();
        Long earnings = EntryCandidateSnapshotEntity.normalizeDaysToEvent(
                earningsMap != null ? earningsMap.get(symbol) : null);
        snapshot.setDaysToEarnings(earnings);
        snapshot.setEarningsWithin14Days(earnings != null && earnings <= 14L);

        var exDivMap = ledger.getExDividendBySymbol();
        Long dividend = EntryCandidateSnapshotEntity.normalizeDaysToEvent(
                exDivMap != null ? exDivMap.get(symbol) : null);
        snapshot.setDaysToDividend(dividend);
        snapshot.setDividendWithin14Days(dividend != null && dividend <= 14L);
    }

    private void enrichTopCandidatesWithAi(
            List<SingleSpreadRankedResult> results,
            SearchLedger ledger
    ) {
        if (results == null || results.isEmpty()) return;

        int limit = Math.min(MAX_AI_EXPLANATIONS_PER_RUN, results.size());

        for (int i = 0; i < limit; i++) {
            try {
                AiCandidateSnapshot snapshot = toAiSnapshot(results.get(i), ledger);
                AiExplanation explanation = aiTradeAdvisorService.explainCandidate(snapshot);

                ledger.getAiExplanationBySnapshotId()
                        .put(results.get(i).entryCandidateSnapshotId(), explanation);

            } catch (Exception e) {
                log.warn("AI failed: {}", e.getMessage());
            }
        }
    }

    private AiCandidateSnapshot toAiSnapshot(
            SingleSpreadRankedResult ranked,
            SearchLedger ledger
    ) {
        return AiCandidateSnapshot.builder()
                .symbol(ranked.symbol())
                .underlyingPrice(ledger.getUnderlyingPrices().get(ranked.symbol()))
                .dte(ranked.dte())
                .ivr(ranked.ivRank())
                .build();
    }
    

    private double computeTrendAlignmentMultiplier(SpreadDecision side, TechnicalRegimeSnapshot tech) {
        boolean isPut = side == SpreadDecision.PUT_VERTICAL;
        String sma = tech.smaRegime();
        String adx = tech.adxBucket();
        boolean strongContra =
                (isPut  && "BELOW".equals(sma)) ||
                (!isPut && "ABOVE".equals(sma));
        boolean mildContra =
                (isPut  && "RECOVERY".equals(sma)) ||
                (!isPut && "PULLBACK".equals(sma));
        if (!strongContra && !mildContra) return 1.0;
        return switch (adx) {
            case "STRONG"   -> strongContra ? 0.82 : 0.93;
            case "MODERATE" -> strongContra ? 0.87 : 0.97;
            case "WEAK"     -> strongContra ? 0.94 : 1.00;
            default         -> strongContra ? 0.90 : 0.97;
        };
    }

    private double computeMomentumAlignmentScore(SpreadDecision side, TechnicalRegimeSnapshot tech) {
        boolean isPut = side == SpreadDecision.PUT_VERTICAL;

        // MACD direction vs spread side (primary signal, 70%)
        double macdScore = switch (tech.macdBucket()) {
            case "BULLISH" -> isPut ? 0.75 : 0.20;
            case "FLAT"    -> 0.50;
            case "BEARISH" -> isPut ? 0.20 : 0.75;
            default        -> 0.50;
        };

        // RSI position vs spread side (secondary signal, 30%)
        // PUT vertical: overbought = pullback risk; CALL vertical: oversold = bounce risk
        double rsiScore = switch (tech.rsiBucket()) {
            case "OVERSOLD"   -> isPut ? 0.75 : 0.20;
            case "OVERBOUGHT" -> isPut ? 0.20 : 0.75;
            default           -> 0.50; // NEUTRAL or UNKNOWN
        };

        // ADX scales confidence in the directional signal
        double directionScore = 0.70 * macdScore + 0.30 * rsiScore;
        double adxMod = switch (tech.adxBucket()) {
            case "STRONG"   -> 1.20;
            case "MODERATE" -> 1.00;
            case "WEAK"     -> 0.80;
            default         -> 1.00;
        };

        return Math.min(1.0, Math.max(0.0, directionScore * adxMod));
    }

    private double safe01(double v) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, v));
    }

    private String toKnobJson(java.util.Map<String, String> knobs) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (java.util.Map.Entry<String, String> e : knobs.entrySet()) {
            if (!first) sb.append(',');
            sb.append('"').append(e.getKey()).append("\":\"").append(e.getValue()).append('"');
            first = false;
        }
        return sb.append('}').toString();
    }
}
