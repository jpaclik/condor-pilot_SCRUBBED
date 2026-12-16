package com.jep.condors.gex.search;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.data.GexFullAnalysis;
import com.jep.condors.gex.open.GexCalculator;
import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.open.GexRow;
import com.jep.condors.gex.search.stage.support.GexKnobs;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;

import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
public class GexAnalysisService {

    // ============================================================
    // Public APIs (existing callers)
    // ============================================================

    public GexContext analyze(
            String symbol,
            OptionChainsResponse optionChains,
            double spot
    ) {
        return analyzeInternal(symbol, optionChains, spot, null).gex();
    }

    public GexFullAnalysis analyzeFull(
            String symbol,
            OptionChainsResponse optionChains,
            double spot
    ) {
        return analyzeInternal(symbol, optionChains, spot, null);
    }

    // ============================================================
    // New APIs with tuning knobs
    // ============================================================

    public GexContext analyze(
            String symbol,
            OptionChainsResponse optionChains,
            double spot,
            SearchKnobs knobs
    ) {
        return analyzeInternal(symbol, optionChains, spot, knobs).gex();
    }

    public GexFullAnalysis analyzeFull(
            String symbol,
            OptionChainsResponse optionChains,
            double spot,
            SearchKnobs knobs
    ) {
        return analyzeInternal(symbol, optionChains, spot, knobs);
    }

    // ============================================================
    // Internal computation
    // ============================================================

    private GexFullAnalysis analyzeInternal(
            String symbol,
            OptionChainsResponse optionChains,
            double spot,
            SearchKnobs knobs
    ) {

        if (optionChains == null
                || optionChains.getOptions() == null
                || optionChains.getOptions().getOption() == null) {

            return new GexFullAnalysis(
                    new GexContext(
                            0.0, 0.0,
                            0.0, 0.0,
                            null, null,
                            null, null,
                            null, 0.0, null, 0.0,
                            0,
                            false,
                            null, null
                    ),
                    List.of(),
                    List.of()
            );
        }

        // ------------------------------------------------------------
        // Resolve knob values (with defaults)
        // ------------------------------------------------------------

        double strikeWindowLow = knobs == null ? 0.90 :
                knobs.get(GexKnobs.GEX_STRIKE_WINDOW_PRIMARY_LOW);

        double strikeWindowHigh = knobs == null ? 1.10 :
                knobs.get(GexKnobs.GEX_STRIKE_WINDOW_PRIMARY_HIGH);

        int strikeMinPrimary = knobs == null ? 30 :
                knobs.get(GexKnobs.GEX_STRIKE_MIN_PRIMARY);

        int strikeMinFallback = knobs == null ? 20 :
                knobs.get(GexKnobs.GEX_STRIKE_MIN_FALLBACK);

        double diffMax = knobs == null ? 2.5 :
                knobs.get(GexKnobs.GEX_STRIKE_DIFF_MAX_PRIMARY);

        double diffPercentile = knobs == null ? 0.10 :
                knobs.get(GexKnobs.GEX_STRIKE_DIFF_PERCENTILE);

        double minWallDistance = knobs == null ? 0.01 :
                knobs.get(GexKnobs.GEX_MIN_WALL_DISTANCE);

        double minWallConfidence = knobs == null ? 0.20 :
                knobs.get(GexKnobs.GEX_MIN_WALL_CONFIDENCE);

        double clusterRadius = knobs == null ? 0.0 :
                knobs.get(GexKnobs.GEX_CLUSTER_RADIUS);

        // ------------------------------------------------------------
        // 1. Total signed GEX
        // ------------------------------------------------------------

        double totalGex = GexCalculator.computeTotalGexSigned(
                optionChains.getOptions().getOption(),
                spot,
                opt -> opt.getGreeks() == null ? Double.NaN : opt.getGreeks().getGamma(),
                Option::getOpenInterest,
                Option::isCall
        );

        log.debug("{} regime raw totalGex = {}", symbol, String.format("%.3f", totalGex));

        // ------------------------------------------------------------
        // 2. Build rows
        // ------------------------------------------------------------

        List<GexRow> putRows = new ArrayList<>();
        List<GexRow> callRows = new ArrayList<>();

        // IV skew accumulators: avg put midIV / avg call midIV at ~5% OTM band
        double putMidIvSum  = 0.0; int putMidIvCount  = 0;
        double callMidIvSum = 0.0; int callMidIvCount = 0;
        // OI ratio accumulators: put OI / call OI at ~10% OTM band
        long putOiSum = 0L; long callOiSum = 0L;

        for (Option opt : optionChains.getOptions().getOption()) {

            if (opt == null || opt.getGreeks() == null) {
                continue;
            }

            double strike = opt.getStrike();
            double delta = opt.getGreeks().getDelta();
            double gamma = opt.getGreeks().getGamma();
            long oi = opt.getOpenInterest();

            double gexNotional = gamma * oi * 100.0 * spot;

            GexRow row = new GexRow(
                    strike,
                    opt.isCall(),
                    delta,
                    gamma,
                    oi,
                    gexNotional
            );

            if (opt.isCall()) {
                callRows.add(row);
            } else {
                putRows.add(row);
            }

            // IV skew: ~2–8% OTM
            float midIv = opt.getGreeks().midIv;
            if (!opt.isCall() && strike >= spot * 0.92 && strike <= spot * 0.98 && midIv > 0) {
                putMidIvSum  += midIv; putMidIvCount++;
            }
            if (opt.isCall()  && strike >= spot * 1.02 && strike <= spot * 1.08 && midIv > 0) {
                callMidIvSum += midIv; callMidIvCount++;
            }

            // OI ratio: ~1–10% OTM
            if (!opt.isCall() && strike >= spot * 0.90 && strike <= spot * 0.99) putOiSum  += oi;
            if (opt.isCall()  && strike >= spot * 1.01 && strike <= spot * 1.10) callOiSum += oi;
        }

        Double putCallIvSkew = (putMidIvCount >= 2 && callMidIvCount >= 2 && callMidIvSum > 0)
                ? (putMidIvSum / putMidIvCount) / (callMidIvSum / callMidIvCount)
                : null;

        Double putCallOiRatio = callOiSum > 0
                ? (double) putOiSum / callOiSum
                : null;

        // ------------------------------------------------------------
        // 3. Strike increment inference
        // ------------------------------------------------------------

        double strikeIncrement = decideStrikeIncrement(
                optionChains,
                spot,
                strikeWindowLow,
                strikeWindowHigh,
                strikeMinPrimary,
                strikeMinFallback,
                diffMax,
                diffPercentile
        );

        // ------------------------------------------------------------
        // 4. Cluster walls
        // ------------------------------------------------------------

        List<GexCluster> putClusters =
                GexCalculator.clusterGexWalls(putRows, clusterRadius, strikeIncrement, spot);

        List<GexCluster> callClusters =
                GexCalculator.clusterGexWalls(callRows, clusterRadius, strikeIncrement, spot);

        // ------------------------------------------------------------
        // 5. Dominant clusters
        // ------------------------------------------------------------

        GexCluster dominantPut = GexCluster.pickDominantCluster(putClusters);
        GexCluster dominantCall = GexCluster.pickDominantCluster(callClusters);

        double putWallConfidence = dominantPut == null ? 0.0 : dominantPut.getWallConfidence();
        double callWallConfidence = dominantCall == null ? 0.0 : dominantCall.getWallConfidence();

        Double putStrike = dominantPut != null ? dominantPut.getPeakStrike() : null;
        Double callStrike = dominantCall != null ? dominantCall.getPeakStrike() : null;

        Double putDistance = null;
        if (putStrike != null && spot > 0.0) {
            putDistance = (spot - putStrike) / spot;
        }

        Double callDistance = null;
        if (callStrike != null && spot > 0.0) {
            callDistance = (callStrike - spot) / spot;
        }

        // ------------------------------------------------------------
        // 6. Structural wall filters
        // ------------------------------------------------------------

        if (putDistance != null && putDistance < minWallDistance) {
            putStrike = null;
            putWallConfidence = 0.0;
        }

        if (callDistance != null && callDistance < minWallDistance) {
            callStrike = null;
            callWallConfidence = 0.0;
        }

        // ------------------------------------------------------------
        // 7. Cross-type fallback walls
        //    When no same-type wall exists, search the opposite cluster
        //    list for the strongest cluster within 15% of spot.
        //    Confidence is discounted 40% to reflect weaker structural signal.
        // ------------------------------------------------------------

        final double CROSS_TYPE_DISCOUNT  = 0.60;

        // Put fallback uses call clusters that are AT or NEAR spot (≤ spot×1.05).
        // A call wall well above spot does not protect put spreads from downside moves.
        Double fallbackPutWall  = null;
        double fallbackPutConf  = 0.0;
        if (putStrike == null) {
            for (GexCluster c : callClusters) {
                if (c.getPeakStrike() <= spot * 1.05) {
                    double conf = c.getWallConfidence() * CROSS_TYPE_DISCOUNT;
                    if (conf < minWallConfidence) continue;
                    if (conf > fallbackPutConf) {
                        fallbackPutWall = c.getPeakStrike();
                        fallbackPutConf = conf;
                    }
                }
            }
        }

        // Call fallback uses put clusters that are AT or NEAR spot (≥ spot×0.95).
        // A put wall well below spot does not protect call spreads from upside moves.
        Double fallbackCallWall = null;
        double fallbackCallConf = 0.0;
        if (callStrike == null) {
            for (GexCluster c : putClusters) {
                if (c.getPeakStrike() >= spot * 0.95) {
                    double conf = c.getWallConfidence() * CROSS_TYPE_DISCOUNT;
                    if (conf < minWallConfidence) continue;
                    if (conf > fallbackCallConf) {
                        fallbackCallWall = c.getPeakStrike();
                        fallbackCallConf = conf;
                    }
                }
            }
        }

        // ------------------------------------------------------------
        // 8. Snapshot
        // ------------------------------------------------------------

        GexContext snapshot =
                new GexContext(
                        totalGex,
                        Math.abs(totalGex),
                        putWallConfidence,
                        callWallConfidence,
                        putStrike,
                        callStrike,
                        putDistance,
                        callDistance,
                        fallbackPutWall,
                        fallbackPutConf,
                        fallbackCallWall,
                        fallbackCallConf,
                        putClusters.size() + callClusters.size(),
                        false,
                        putCallIvSkew,
                        putCallOiRatio
                );

        return new GexFullAnalysis(snapshot, putClusters, callClusters);
    }

    // ============================================================
    // Strike increment inference (knob driven)
    // ============================================================

    private double decideStrikeIncrement(
            OptionChainsResponse optionChains,
            double spot,
            double lowPct,
            double highPct,
            int minPrimary,
            int minFallback,
            double diffMax,
            double percentile
    ) {

        double low = spot * lowPct;
        double high = spot * highPct;

        List<Double> strikes = new ArrayList<>();

        for (Option opt : optionChains.getOptions().getOption()) {
            double k = opt.getStrike();
            if (k >= low && k <= high) {
                strikes.add(k);
            }
        }

        if (strikes.size() < minPrimary) {

            low = spot * (lowPct - 0.05);
            high = spot * (highPct + 0.05);
            strikes.clear();

            for (Option opt : optionChains.getOptions().getOption()) {
                double k = opt.getStrike();
                if (k >= low && k <= high) {
                    strikes.add(k);
                }
            }
        }

        if (strikes.size() < minFallback) {
            return 1.0;
        }

        strikes.sort(Double::compare);

        List<Double> diffs = new ArrayList<>();
        double prev = strikes.get(0);

        for (int i = 1; i < strikes.size(); i++) {

            double cur = strikes.get(i);

            if (cur == prev) {
                continue;
            }

            double d = cur - prev;
            prev = cur;

            if (d <= diffMax) {
                diffs.add(d);
            }
        }

        if (diffs.isEmpty()) {
            return 5.0;
        }

        diffs.sort(Double::compare);

        int idx = (int) Math.floor(percentile * (diffs.size() - 1));
        double step = diffs.get(idx);

        if (step <= 0.55) {
            return 0.5;
        }
        if (step <= 1.25) {
            return 1.0;
        }
        if (step <= 2.75) {
            return 2.5;
        }

        return 5.0;
    }

    // debugGexSide unchanged
}