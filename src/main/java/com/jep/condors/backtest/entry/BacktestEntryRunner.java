package com.jep.condors.backtest.entry;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jep.condors.backtest.chain.OptionChainSnapshotEntity;
import com.jep.condors.backtest.chain.OptionChainSnapshotRepository;
import com.jep.condors.backtest.ohlc.BacktestTechnicalService;
import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.data.GexFullAnalysis;
import com.jep.condors.gex.entry.regime.RegimeDecision;
import com.jep.condors.gex.entry.regime.RegimeFilterV1;
import com.jep.condors.gex.open.PlacementMode;
import com.jep.condors.gex.search.GexAnalysisService;
import com.jep.condors.gex.search.OptionChainFilter;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.gex.search.stage.buildspreads.FinalSpreadSelector;
import com.jep.condors.gex.search.stage.buildspreads.PlacementRanker;
import com.jep.condors.gex.search.stage.buildspreads.SpreadStructureFilter;
import com.jep.condors.gex.search.SpreadScoringService;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import com.jep.condors.versioning.CondorLogicVersions;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;

import lombok.RequiredArgsConstructor;

/**
 * Replays the entry search pipeline against historical option_chain_snapshot data.
 *
 * Bypasses all live-data stages (LoadSymbols, LoadMarketData) and inlines the
 * equivalent logic using ThetaData EOD snapshots.  GEX analysis, spread filtering,
 * scoring, and placement ranking all reuse the production components unchanged.
 *
 * Simplifications vs live pipeline (documented for backtest interpretation):
 *   - Technical regime (SMA, RSI, MACD, ADX) = NEUTRAL — no historical OHLC data.
 *     All entries pass RegimeFilterV1; momentum contributes a flat 0.40 to tech score.
 *   - IVR = 0.5 (neutral); HV30 = 0.0; IV30 = ATM IV from snapshot.
 *   - Wall stability gate bypassed (no historical gex_wall_analysis_snapshot for replay dates).
 *   - Iron condor candidates not emitted — individual PUT/CALL spreads only.
 *   - No EntryCandidateSnapshotEntity records created; results go to backtest_entry_candidate.
 */
@Service
@RequiredArgsConstructor
public class BacktestEntryRunner {

    private static final Logger log = LoggerFactory.getLogger(BacktestEntryRunner.class);

    // Default knob values from BuildSpreadKnobs
    private static final double MIN_SPREAD_WIDTH     = 5.0;
    private static final double MIN_CREDIT_PER_WIDTH = 0.08;
    private static final double MIN_ABSOLUTE_CREDIT  = 0.20;
    private static final double MIN_OTM_PCT          = 6.0;
    private static final double MIN_SHORT_THETA      = 0.02;
    private static final double MIN_THETA_VEGA_RATIO = 0.04;
    private static final double MAX_SHORT_DELTA      = 0.22;
    private static final int    MAX_SPREADS_PER_SYM  = 2;

    // Blend weights (sum = 1.0): W_ECON raised, W_GEX cut based on V2 analysis showing GEX score is anti-predictive above Q4
    private static final double W_STRUCT = 0.375;
    private static final double W_ECON   = 0.400;
    private static final double W_GEX    = 0.100;
    private static final double W_TECH   = 0.125;
    static final String PARAMS_VERSION = "PARAMS_V4";

    // Fallback when OHLC data unavailable: FLAT MACD (0.50) + NEUTRAL RSI (0.50) + WEAK ADX (×0.80) = 0.40
    private static final double NEUTRAL_TECH_SCORE = 0.40;

    private static final List<String> SYMBOLS = List.of(
        "BA",   "XOM",  "EEM",  "AMZN", "TXN",  "NEE",  "ARM",  "MS",
        "CVX",  "WMT",  "XLE",  "SLB",  "AAPL", "UNH",  "NFLX", "XLK",
        "HON",  "JNJ",  "TSM",  "TGT",  "C",    "IBM",  "NVDA", "DUK",
        "PG",   "IWM",  "AVGO", "PEP",  "SO",   "AMD",  "MRK",  "KO",
        "XLV",  "OXY",  "ETSY", "LOW",  "PFE",  "XLB",  "BAC"
    );

    private final OptionChainSnapshotRepository    chainRepo;
    private final HistoricalOptionChainAdapter     chainAdapter;
    private final GexAnalysisService               gexAnalysisService;
    private final OptionChainFilter                optionChainFilter;
    private final SpreadStructureFilter            spreadStructureFilter;
    private final SpreadScoringService             spreadScoringService;
    private final RegimeFilterV1                   regimeFilter;
    private final PlacementRanker                  placementRanker;
    private final FinalSpreadSelector              finalSpreadSelector;
    private final BacktestEntryCandidateRepository resultRepo;
    private final BacktestTechnicalService         technicalService;

    /**
     * Replays all 39 symbols for one (replayDate, expiration) combination.
     *
     * @return number of candidate rows persisted
     */
    public int runForDate(LocalDate replayDate, String expiration) {
        int dte = (int) ChronoUnit.DAYS.between(replayDate, LocalDate.parse(expiration));
        if (dte < 14 || dte > 60) {
            log.info("Skipping replay date={} exp={} DTE={} — outside 14–60 window", replayDate, expiration, dte);
            return 0;
        }

        if (resultRepo.existsByReplayDateAndExpirationAndParamsVersion(replayDate, expiration, PARAMS_VERSION)) {
            log.info("Already run: date={} exp={} version={} — skipping", replayDate, expiration, PARAMS_VERSION);
            return 0;
        }

        int total = 0;
        for (String symbol : SYMBOLS) {
            try {
                total += runForSymbol(replayDate, expiration, symbol, dte);
            } catch (Exception e) {
                log.warn("Backtest symbol={} date={} exp={} failed: {}", symbol, replayDate, expiration, e.getMessage());
            }
        }
        log.info("Backtest date={} exp={} dte={} → {} candidates", replayDate, expiration, dte, total);
        return total;
    }

    // ─────────────────────────────────────────────────────────────────────────

    private int runForSymbol(LocalDate replayDate, String expiration, String symbol, int dte) {
        List<OptionChainSnapshotEntity> entities =
                chainRepo.findBySymbolAndSnapshotDateAndExpiration(symbol, replayDate, expiration);
        if (entities.isEmpty()) return 0;

        double spot = chainAdapter.getSpot(entities);
        if (spot <= 0) return 0;

        double atmIv = chainAdapter.getAtmIv(entities, spot);
        OptionChainsResponse chains = chainAdapter.toOptionChainsResponse(entities, symbol);

        GexFullAnalysis full = gexAnalysisService.analyzeFull(symbol, chains, spot);
        if (full == null || full.gex() == null) return 0;

        GexContext gex = full.gex();

        // Build spread candidates (replicate GexProfileService.generateGexProfile logic)
        List<ScoredSpread> rawCandidates = buildGexProfileCandidates(chains, spot);
        if (rawCandidates.isEmpty()) return 0;

        // Attach long legs (standard production component)
        rawCandidates = optionChainFilter.filterAndAttachLongLegs(symbol, rawCandidates, chains, spot);
        if (rawCandidates.isEmpty()) return 0;

        // Structure filters with default knob values
        rawCandidates = spreadStructureFilter.enforceWidthCredit(rawCandidates, MIN_ABSOLUTE_CREDIT, MIN_CREDIT_PER_WIDTH, MIN_SPREAD_WIDTH);
        rawCandidates = spreadStructureFilter.enforceOtmFilter(rawCandidates, spot, MIN_OTM_PCT);
        rawCandidates = spreadStructureFilter.enforceGreeksFilter(rawCandidates, MIN_SHORT_THETA, MIN_THETA_VEGA_RATIO);
        rawCandidates = spreadStructureFilter.enforceShortDeltaFilter(rawCandidates, MAX_SHORT_DELTA);
        if (rawCandidates.isEmpty()) return 0;

        // Economic greeks scoring — real IV rank from 252-day rolling percentile (0–100 scale)
        double ivRank = technicalService.computeIvRank(symbol, replayDate, atmIv);
        double iv30   = atmIv > 0 ? atmIv : 0.25;
        spreadScoringService.scoreEconomicGreeksComposite(
                rawCandidates, spot,
                0.40f, 0.25f, 0.10f, 0.15f, 0.10f,
                dte, ivRank, iv30, 0.0);

        // Regime filter — real tech snapshot from historical OHLC when available
        TechnicalRegimeSnapshot tech = technicalService.build(symbol, replayDate, spot, ivRank);
        Double sma30  = Double.isFinite(tech.sma30())  ? tech.sma30()  : null;
        Double sma200 = Double.isFinite(tech.sma200()) ? tech.sma200() : null;
        RegimeDecision regime = regimeFilter.evaluate(symbol, tech.atrBucket(), spot, sma30, sma200);
        if (!regime.allowEntry()) return 0;

        double expectedMove = estimateExpectedMove(spot, ivRank, dte);

        List<BacktestEntryCandidateEntity> toSave  = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        for (SpreadDecision side : List.of(SpreadDecision.PUT_VERTICAL, SpreadDecision.CALL_VERTICAL)) {

            Double wallStrike = side == SpreadDecision.PUT_VERTICAL
                    ? gex.dominantPutStrike() : gex.dominantCallStrike();
            double wallConf = side == SpreadDecision.PUT_VERTICAL
                    ? gex.putWallConfidence() : gex.callWallConfidence();

            List<ScoredSpread> sideCandidates = new ArrayList<>();
            for (ScoredSpread s : rawCandidates) {
                if (s.getShortLeg() == null) continue;
                boolean isPut  = !s.isCall();
                if (side == SpreadDecision.PUT_VERTICAL  && !isPut)   continue;
                if (side == SpreadDecision.CALL_VERTICAL &&  isPut)   continue;

                if (wallStrike != null) {
                    double distEm = side == SpreadDecision.PUT_VERTICAL
                            ? (wallStrike - s.getShortStrike()) / expectedMove
                            : ((double) s.getShortStrike() - wallStrike) / expectedMove;
                    double containment = distEm <= 0.0 ? 0.0 : Math.min(1.0, distEm / 0.5);
                    s.setWallStrike(wallStrike);
                    s.setExpectedMove(expectedMove);
                    s.setContainmentDistEm(distEm);
                    s.setContainmentScore(containment);
                    s.setSideWallConfidence(wallConf);
                } else {
                    s.setWallStrike(null);
                    s.setExpectedMove(expectedMove);
                }
                sideCandidates.add(s);
            }

            List<ScoredSpread> ranked = placementRanker.rankCandidates(
                    sideCandidates, spot, dte, ivRank, side, wallConf, wallStrike);
            if (ranked.isEmpty()) continue;

            List<ScoredSpread> chosen = finalSpreadSelector.chooseTop(ranked, side, MAX_SPREADS_PER_SYM);

            for (ScoredSpread spread : chosen) {
                toSave.add(toEntity(spread, side, replayDate, expiration, symbol,
                        dte, spot, atmIv, gex, tech, now));
            }
        }

        if (!toSave.isEmpty()) {
            resultRepo.saveAll(toSave);
        }
        return toSave.size();
    }

    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Replicates GexProfileService.generateGexProfile() using the adapter chain.
     * Returns ScoredSpread rows with short legs set; long legs not yet attached.
     */
    private List<ScoredSpread> buildGexProfileCandidates(OptionChainsResponse chains, double spot) {
        if (chains == null || chains.getOptions() == null || chains.getOptions().getOption() == null) {
            return List.of();
        }

        List<ScoredSpread> rows = new ArrayList<>();
        for (Option opt : chains.getOptions().getOption()) {
            Greeks g = opt.getGreeks();
            if (g == null) continue;

            float deltaF = g.getDelta();
            float gammaF = g.getGamma();
            if (!Float.isFinite(deltaF) || !Float.isFinite(gammaF)) continue;
            if (Math.abs(deltaF) < 0.02) continue;

            int oi = Math.max(0, opt.getOpenInterest());
            if (oi == 0) continue;

            double strike = opt.getStrike();
            boolean isCall = opt.isCall();

            if (spot > 0.0) {
                if (isCall && strike < spot) continue;
                if (!isCall && strike > spot) continue;
            }

            double signedGex = deltaF * gammaF * oi * spot;

            ScoredSpread row = new ScoredSpread();
            row.setCall(isCall);
            row.setSide(isCall ? "CALL" : "PUT");
            row.setSideOrder(isCall ? 1 : 0);
            row.setGexSigned(signedGex);
            row.setShortLeg(opt);
            row.setShortStrike(opt.getStrike());
            row.setShortDelta(deltaF);
            rows.add(row);
        }

        rows.sort(Comparator.comparing(ScoredSpread::getSideOrder, Comparator.reverseOrder())
                             .thenComparing(s -> (double) s.getShortLeg().getStrike(), Comparator.reverseOrder()));
        return rows;
    }

    private BacktestEntryCandidateEntity toEntity(
            ScoredSpread spread, SpreadDecision side,
            LocalDate replayDate, String expiration, String symbol,
            int dte, double spot, double atmIv, GexContext gex,
            TechnicalRegimeSnapshot tech,
            LocalDateTime now) {

        double economicScore  = safe01(spread.getScoreComposite());
        double structureScore = safe01(spread.getPolicyScore() != null ? spread.getPolicyScore() : 0.0);
        double gexContainment = spread.getContainmentScore()   != null ? spread.getContainmentScore()   : 0.0;
        double gexWallConf    = spread.getSideWallConfidence() != null ? spread.getSideWallConfidence() : 0.0;
        double gexAlignment   = spread.getShortLegGexScore()  != null ? spread.getShortLegGexScore()   : 0.0;
        double gexRiskScore   = (0.50 * gexContainment) + (0.30 * gexWallConf) + (0.20 * gexAlignment);
        double techScore      = tech != null && !tech.dataWarning() ? computeTechScore(tech) : NEUTRAL_TECH_SCORE;
        double blendedScore   = safe01(W_STRUCT * structureScore + W_ECON * economicScore
                                     + W_GEX * gexRiskScore + W_TECH * techScore);

        Double shortDelta = (spread.getShortLeg() != null && spread.getShortLeg().getGreeks() != null)
                ? (double) spread.getShortLeg().getGreeks().getDelta() : null;

        Double longStrike = spread.getLongLeg() != null
                ? (double) spread.getLongLeg().getStrike() : null;

        double width = longStrike != null
                ? Math.abs(spread.getShortStrike() - longStrike) : 0.0;

        String mode = spread.getPlacementMode() != null
                ? spread.getPlacementMode().name() : PlacementMode.UNANCHORED.name();

        return BacktestEntryCandidateEntity.builder()
                .replayDate(replayDate)
                .expiration(expiration)
                .symbol(symbol)
                .side(side.name())
                .shortStrike((double) spread.getShortStrike())
                .longStrike(longStrike)
                .credit((double) spread.getSpreadFee())
                .width(width)
                .dte(dte)
                .spotPrice(spot)
                .shortDelta(shortDelta)
                .atmIv(atmIv)
                .economicScore(economicScore)
                .structureScore(structureScore)
                .gexScore(gexRiskScore)
                .blendedScore(blendedScore)
                .placementMode(mode)
                .wallStrike(safeDouble(spread.getWallStrike()))
                .wallConfidence(safeDouble(spread.getSideWallConfidence()))
                .containmentDistEm(safeDouble(spread.getContainmentDistEm()))
                .containmentScore(safeDouble(spread.getContainmentScore()))
                .gexBias(gex.bias() != null ? gex.bias().name() : null)
                .totalGex(safeDouble(gex.signedTotalGex()))
                .logicVersion(CondorLogicVersions.LOGIC_VERSION)
                .paramsVersion(PARAMS_VERSION)
                .createdAt(now)
                .build();
    }

    /** Tech score: (macdScore + rsiScore) / 2 × adxMultiplier, all in [0,1]. */
    private static double computeTechScore(TechnicalRegimeSnapshot tech) {
        double macdScore = "BULLISH".equals(tech.macdBucket()) ? 1.0
                         : "BEARISH".equals(tech.macdBucket()) ? 0.0 : 0.5;
        double rsiScore  = "OVERSOLD".equals(tech.rsiBucket())    ? 1.0
                         : "OVERBOUGHT".equals(tech.rsiBucket())  ? 0.0 : 0.5;
        double adxMult   = "STRONG".equals(tech.adxBucket())  ? 1.0
                         : "WEAK".equals(tech.adxBucket())    ? 0.80 : 0.90;
        return safe01((macdScore + rsiScore) / 2.0 * adxMult);
    }

    private static double estimateExpectedMove(double spot, double ivRank, long dte) {
        // ivRank is 0-100 scale — mirrors GexSuggestionService.computeExpectedMove
        double impliedVol = 0.18 + (Math.max(0.0, Math.min(100.0, ivRank)) / 100.0) * 0.32;
        return spot * impliedVol * Math.sqrt(dte / 365.0);
    }

    private static double safe01(double v) {
        if (!Double.isFinite(v)) return 0.0;
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static Double safeDouble(Double v) {
        return (v == null || !Double.isFinite(v)) ? null : v;
    }
}
