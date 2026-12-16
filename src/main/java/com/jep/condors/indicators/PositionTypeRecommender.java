package com.jep.condors.indicators;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * FINAL VERSION — 2025-12-08
 *
 * Enhancements:
 *  - Overbought bearish reversal detection (RSI>=70 && MACD hist < 0)
 *  - Oversold bullish reversal detection
 *  - ADX-based trend reinforcement
 *  - Clean pick() signature (no compile errors)
 */
public class PositionTypeRecommender {

    private static final Logger log = LoggerFactory.getLogger(PositionTypeRecommender.class);

    // =====================================================================
    // ENUMS / POJOS
    // =====================================================================
    public enum PositionType { PUT_VERTICAL, CALL_VERTICAL, IRON_CONDOR, NONE }

    public static class Inputs {
        public String symbol;
        public double price;
        public double ivRank;
        public double iv30day;
        public double sma30;
        public double sma200;
        public double rsi14;
        public double macd;
        public double macdSignal;
        public double macdHist;
        public double atr14;
        public int dte;
        public boolean hasEarningsSoon;

        public double adx14;
        public double plusDI;
        public double minusDI;
    }

    public static class RecommendationScore {
        private final int putScore;
        private final int callScore;
        private final int icScore;

        public RecommendationScore(int putScore, int callScore, int icScore) {
            this.putScore = putScore;
            this.callScore = callScore;
            this.icScore   = icScore;
        }

        public int getPutScore()  { return putScore; }
        public int getCallScore() { return callScore; }
        public int getIcScore()   { return icScore; }
    }

    public static class RecommendationResult {
        public final PositionType type;
        public final RecommendationScore scores;
        public final String rationale;
        public final double targetShortDelta;

        public RecommendationResult(PositionType type, RecommendationScore scores,
                                    String rationale, double targetShortDelta) {
            this.type = type;
            this.scores = scores;
            this.rationale = rationale;
            this.targetShortDelta = targetShortDelta;
        }
    }

    // =====================================================================
    // WEIGHTS & THRESHOLDS
    // =====================================================================
    private static final int W_TREND_STRONG    = 2;
    private static final int W_MOMENTUM        = 1;
    private static final int W_NEUTRAL_BASE    = 2;
    private static final int W_RANGE_BONUS     = 1;
    private static final int W_CHOP_BONUS      = 1;
    private static final int W_VOLRANK_HIGH    = 2;
    private static final int W_VOLRANK_MED     = 1;
    private static final int W_VOLRANK_LOW_PEN = -1;

    private static final int W_IC_FALLBACK     = 1;

    private static final int W_ADX_WEAK_IC     = 1;
    private static final int W_ADX_STRONG_DIR  = 1;

    private static final double DELTA_IC_DEFAULT      = 0.20;
    private static final double DELTA_VERTICAL_BASE   = 0.20;
    private static final double DELTA_VERTICAL_STRONG = 0.25;

    private static final double SMA_NEAR_PCT = 0.02;
    private static final double MACD_HIST_NEAR = 0.05;
    private static final double RSI_NEUTRAL_LOW  = 40.0;
    private static final double RSI_NEUTRAL_HIGH = 60.0;

    // =====================================================================
    // PUBLIC API
    // =====================================================================
    public RecommendationResult recommend(Inputs in, String symbolLabel) {

        String sym = (symbolLabel != null && !symbolLabel.isBlank())
                ? symbolLabel
                : (in.symbol != null ? in.symbol : "");

        boolean bullishTrend  = isBullishTrend(in);
        boolean bearishTrend  = isBearishTrend(in);
        boolean neutralTrend  = isNeutralTrend(in);
        boolean bullMomentum  = in.macdHist > 0.0 || in.rsi14 >= 55.0;
        boolean bearMomentum  = in.macdHist < 0.0 || in.rsi14 <= 45.0;
        boolean neutralRange  = isNeutralRange(in);

        double ivr = in.ivRank;

        RecommendationScore scores = score(
                bullishTrend, bearishTrend, neutralTrend,
                bullMomentum, bearMomentum, neutralRange,
                ivr,
                in.adx14, in.plusDI, in.minusDI,
                in.rsi14, in.macdHist
        );

        PositionType type = pick(scores);

        double delta = chooseTargetDelta(
                type,
                bullishTrend, bearishTrend,
                bullMomentum, bearMomentum,
                ivr
        );

        String rationale = buildRationale(
                type, scores,
                bullishTrend, bearishTrend, neutralTrend,
                bullMomentum, bearMomentum,
                neutralRange, ivr, in
        );

        log.debug("{} recommendation => {} | put={} call={} ic={}",
                sym, type, scores.getPutScore(),
                scores.getCallScore(), scores.getIcScore()
        );

        return new RecommendationResult(type, scores, rationale, delta);
    }

    // =====================================================================
    // SCORING ENGINE
    // =====================================================================
    private RecommendationScore score(
            boolean bullishTrend,
            boolean bearishTrend,
            boolean neutralTrend,
            boolean bullMomentum,
            boolean bearMomentum,
            boolean neutralRange,
            double ivr,
            double adx14, double plusDI, double minusDI,
            double rsi, double macdHist
    ) {
        int putScore = 0;
        int callScore = 0;
        int icScore = 0;

        // === Trend contributions ===
        if (bullishTrend) {
            putScore += W_TREND_STRONG;
            if (bullMomentum) putScore += W_MOMENTUM;
        }
        if (bearishTrend) {
            callScore += W_TREND_STRONG;
            if (bearMomentum) callScore += W_MOMENTUM;
        }

        // === Neutral → IC
        boolean neutralish = neutralTrend || (!bullishTrend && !bearishTrend);
        int volScore = volScoreForSelling(ivr);

        if (neutralish) {
            icScore += W_NEUTRAL_BASE;
            if (neutralRange) icScore += W_RANGE_BONUS;
            icScore += Math.max(volScore, 0);
        }
        if (bullMomentum && bearMomentum) {
            icScore += W_CHOP_BONUS;
        }
        if (!bullishTrend && !bearishTrend && volScore >= 0) {
            icScore += W_IC_FALLBACK;
        }

        // === ADX reinforcement ===
        boolean hasAdx = adx14 > 0.0 && adx14 <= 100.0;

        if (hasAdx && adx14 < 18.0) {
            icScore += W_ADX_WEAK_IC;    // chop → prefer IC
        }
        if (hasAdx && adx14 >= 25.0) {
            if (plusDI > minusDI && bullishTrend) {
                putScore += W_ADX_STRONG_DIR;
            }
            if (minusDI > plusDI && bearishTrend) {
                callScore += W_ADX_STRONG_DIR;
            }
        }

        // =====================================================================
        // NEW: Short-term reversal overlays (FIXES QQQ PUT SPREAD ISSUE)
        // =====================================================================
        if (isShortTermBearish(rsi, macdHist)) {
            // Overbought + weakening → avoid sells on PUT side
            callScore += 2;
            putScore  -= 2;
        }

        if (isShortTermBullish(rsi, macdHist)) {
            // Oversold + strengthening → avoid CALL side
            putScore += 2;
            callScore -= 2;
        }

        return new RecommendationScore(putScore, callScore, icScore);
    }

    // =====================================================================
    // REVERSAL DETECTION
    // =====================================================================
    private boolean isShortTermBearish(double rsi, double macdHist) {
        return (rsi >= 70.0 && macdHist < 0.0);
    }

    private boolean isShortTermBullish(double rsi, double macdHist) {
        return (rsi <= 30.0 && macdHist > 0.0);
    }

    // =====================================================================
    // TREND SIGNALS
    // =====================================================================
    private boolean isBullishTrend(Inputs in) {
        int v = 0;
        if (in.sma30 > in.sma200 * 1.005) v++;
        if (in.price > in.sma200 * 1.005) v++;
        if (in.rsi14 >= 55.0) v++;
        return v >= 2;
    }

    private boolean isBearishTrend(Inputs in) {
        int v = 0;
        if (in.sma30 < in.sma200 * 0.995) v++;
        if (in.price < in.sma200 * 0.995) v++;
        if (in.rsi14 <= 45.0) v++;
        return v >= 2;
    }

    private boolean isNeutralTrend(Inputs in) {
        boolean smaNear  = Math.abs(in.sma30 - in.sma200) / Math.max(in.sma200, 1e-9) <= SMA_NEAR_PCT;
        boolean rsiMid   = in.rsi14 >= RSI_NEUTRAL_LOW && in.rsi14 <= RSI_NEUTRAL_HIGH;
        boolean macdFlat = Math.abs(in.macdHist) <= MACD_HIST_NEAR;
        return (smaNear ? 1 : 0) + (rsiMid ? 1 : 0) + (macdFlat ? 1 : 0) >= 2;
    }

    private boolean isNeutralRange(Inputs in) {
        if (in.atr14 <= 0 || in.price <= 0) return false;
        double atrPct = in.atr14 / in.price;
        boolean atrModest = atrPct <= 0.025;
        boolean macdFlat = Math.abs(in.macdHist) <= MACD_HIST_NEAR;
        return atrModest && macdFlat;
    }

    // =====================================================================
    // PICK BEST POSITION TYPE
    // =====================================================================
    private PositionType pick(RecommendationScore s) {
        int put = s.getPutScore();
        int call = s.getCallScore();
        int ic = s.getIcScore();

        if (ic >= put && ic >= call && ic > 0) return PositionType.IRON_CONDOR;
        if (put >= call && put > 0) return PositionType.PUT_VERTICAL;
        if (call > 0) return PositionType.CALL_VERTICAL;

        return PositionType.NONE;
    }

    // =====================================================================
    // DELTA SELECTION
    // =====================================================================
    private double chooseTargetDelta(PositionType type,
                                     boolean bullTrend, boolean bearTrend,
                                     boolean bullMomentum, boolean bearMomentum,
                                     double ivr) {
        return switch (type) {
            case IRON_CONDOR -> (ivr < 15.0 ? 0.18 : (ivr >= 40.0 ? 0.22 : DELTA_IC_DEFAULT));
            case PUT_VERTICAL ->
                    (bullTrend && bullMomentum ? DELTA_VERTICAL_STRONG : DELTA_VERTICAL_BASE);
            case CALL_VERTICAL ->
                    (bearTrend && bearMomentum ? DELTA_VERTICAL_STRONG : DELTA_VERTICAL_BASE);
            default -> DELTA_IC_DEFAULT;
        };
    }

    // =====================================================================
    // VOLATILITY SCORING
    // =====================================================================
    private int volScoreForSelling(double ivr) {
        if (ivr >= 40.0) return W_VOLRANK_HIGH;
        if (ivr >= 25.0) return W_VOLRANK_MED;
        if (ivr < 15.0)  return W_VOLRANK_LOW_PEN;
        return 0;
    }

    // =====================================================================
    // RATIONALE STRING
    // =====================================================================
    private String buildRationale(PositionType type, RecommendationScore s,
                                  boolean bullishTrend, boolean bearishTrend,
                                  boolean neutralTrend,
                                  boolean bullMomentum, boolean bearMomentum,
                                  boolean neutralRange,
                                  double ivr, Inputs in) {

        StringBuilder sb = new StringBuilder();
        sb.append("Scores: Put=").append(s.getPutScore())
          .append(" Call=").append(s.getCallScore())
          .append(" IC=").append(s.getIcScore())
          .append(" | ");

        switch (type) {
            case IRON_CONDOR -> {
                sb.append("Neutral / range-bound conditions. IVR=")
                  .append(String.format("%.1f", ivr));
            }
            case PUT_VERTICAL -> {
                sb.append("Bullish bias with momentum. IVR=")
                  .append(String.format("%.1f", ivr));
            }
            case CALL_VERTICAL -> {
                sb.append("Bearish bias or overbought reversal. IVR=")
                  .append(String.format("%.1f", ivr));
            }
            default -> sb.append("No clear directional edge. IVR=")
                         .append(String.format("%.1f", ivr));
        }

        return sb.toString();
    }
}
