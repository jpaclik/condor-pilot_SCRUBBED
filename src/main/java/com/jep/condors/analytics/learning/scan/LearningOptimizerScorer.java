package com.jep.condors.analytics.learning.scan;

import org.springframework.stereotype.Component;

/**
 * Learning-only optimizer scorer (V1).
 *
 * Goals:
 * - Pure / deterministic (no service calls)
 * - Explainable, stable heuristic score in [0..1]
 * - Uses only fields already present on LearningCandidateSnapshotEntity
 *
 * IMPORTANT:
 * - This is NOT a trade decision gate.
 * - This does NOT construct spreads or compute greeks.
 * - This score is meant to support ranking + later outcome correlation / ML.
 */
@Component
public class LearningOptimizerScorer {

    /**
     * Returns a score in [0..1].
     */
    public double score(LearningCandidateSnapshotEntity snap) {
        if (snap == null) {
            return 0.0;
        }

        double score = 0.0;

        score += scoreGex(snap);
        score += scoreTechnicals(snap);
        score += scoreVolatility(snap);
        score += scoreRiskFlags(snap);

        return clamp01(score);
    }

    /* =====================================================
     * GEX contribution (structural edge proxy)
     * ===================================================== */

    private double scoreGex(LearningCandidateSnapshotEntity snap) {
        String regime = snap.getGexRegime();
        if (regime == null) {
            return 0.0;
        }

        return switch (regime) {
            case "POSITIVE" -> 0.30;
            case "NEGATIVE" -> 0.10;
            case "NEUTRAL"  -> 0.15;
            default         -> 0.0;
        };
    }

    /* =====================================================
     * Technical regime contribution (light sanity signal)
     * ===================================================== */

    private double scoreTechnicals(LearningCandidateSnapshotEntity snap) {
        double score = 0.0;

        // SMA regime (trend)
        String smaRegime = snap.getSma30VsSma200();
        if ("ABOVE".equals(smaRegime)) {
            score += 0.10;
        } else if ("FLAT".equals(smaRegime)) {
            score += 0.05;
        } else if ("BELOW".equals(smaRegime)) {
            score += 0.00;
        }

        // RSI bucket (avoid extremes)
        String rsi = snap.getRsiBucket();
        if ("NEUTRAL".equals(rsi)) {
            score += 0.10;
        } else if ("OVERSOLD".equals(rsi) || "OVERBOUGHT".equals(rsi)) {
            score += 0.05;
        }

        return score;
    }

    /* =====================================================
     * Volatility contribution (IVR sweet spot)
     * ===================================================== */

    private double scoreVolatility(LearningCandidateSnapshotEntity snap) {
        String ivr = snap.getIvrBucket();
        if (ivr == null) {
            return 0.0;
        }

        return switch (ivr) {
            case "MID"  -> 0.20;
            case "HIGH" -> 0.15;
            case "LOW"  -> 0.05;
            default     -> 0.0;
        };
    }

    /* =====================================================
     * Risk penalties (still learning-friendly; no hard gates)
     * ===================================================== */

    private double scoreRiskFlags(LearningCandidateSnapshotEntity snap) {
        double penalty = 0.0;

        if (safeBool(snap.isBlockedByEarnings())) {
            penalty += 0.30;
        }
        if (safeBool(snap.isBlockedByDividend())) {
            penalty += 0.10;
        }
        if (safeBool(snap.isBlockedByCorrelation())) {
            penalty += 0.10;
        }
        if (safeBool(snap.isBlockedByLiquidity())) {
            penalty += 0.10;
        }

        return -penalty;
    }

    /* =====================================================
     * Helpers
     * ===================================================== */

    private double clamp01(double v) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        if (v < 0.0) {
            return 0.0;
        }
        if (v > 1.0) {
            return 1.0;
        }
        return v;
    }

    /**
     * Defensive wrapper in case any boolean fields are boxed in the entity layer.
     * If your entity uses primitive boolean, this is harmless.
     */
    private boolean safeBool(boolean b) {
        return b;
    }
}

