package com.jep.condors.gex.open;

import lombok.Builder;
import lombok.Getter;

/**
 * Combines GEX, credit, R/R, IVR, delta and liquidity into a single 0..1 score
 * for an Iron Condor candidate.
 *
 * This class is deliberately dumb about your domain types – you feed it
 * the numbers you care about (credit, deltas, IVR, etc.) and it returns
 * a breakdown plus a final score.
 */
public class IronCondorScoringEngine {

    @Getter
    @Builder
    public static class Inputs {
        private String symbol;

        // GEX / symbol-level stuff
        private double gexScore;      // 0..1 from GexWatchlistScorer.Row.getScore()

        // Price / structure
        private double spot;
        private double shortPutStrike;
        private double longPutStrike;
        private double shortCallStrike;
        private double longCallStrike;
        private double spreadWidth;   // per side (e.g. 5.0)

        // Credit / risk for the *whole* IC (both sides combined, per 1-lot)
        private double totalCredit;   // dollars received
        private double maxLoss;       // worst-case dollars loss (after credit)

        // Volatility
        private double ivRank;        // 0..100

        // Deltas of the *short* legs
        private double shortPutDelta;   // e.g. -0.20 (sign allowed)
        private double shortCallDelta;  // e.g.  0.18

        // Liquidity proxies
        private double avgBidAskPctOfMid;   // 0.0 = perfect, 0.2 = 20% of mid
        private long minOpenInterest;       // min OI across the 4 legs
        
        // Short-leg execution liquidity (for OPEN decisions only)
        private double shortLegBidAskPctOfMid; // e.g. 0.04 = 4%
        private long shortLegOpenInterest;     // OI of the weaker short leg        
    }

    @Getter
    @Builder
    public static class Scores {
        private double gexScore;          // 0..1
        private double creditScore;       // 0..1
        private double rewardRiskScore;   // 0..1
        private double ivrScore;          // 0..1
        private double deltaScore;        // 0..1
        private double liquidityScore;    // 0..1
        private double totalScore;        // 0..1 (weighted blend)
    }

    // Tunable knobs – you can move these into config later.
    private static final double TARGET_SHORT_DELTA = 0.20;
    private static final double MAX_DELTA_DEVIATION = 0.15;       // beyond this, deltaScore → 0

    private static final double MIN_ACCEPTABLE_IVR = 20.0;        // below this, IVR heavily penalized
    private static final double MAX_USEFUL_IVR = 60.0;            // IVR above this treated as “1.0”

    private static final double MIN_CREDIT = 0.75;                // $ per condor
    private static final double MAX_CREDIT = 3.00;

    private static final double MIN_RR = 0.10;                    // credit/maxLoss
    private static final double MAX_RR = 0.40;

    // Debit verticals: reward/risk = (width - debit) / debit
    private static final double MIN_DEBIT_RR = 0.30;             // below this, debit R/R scores 0
    private static final double MAX_DEBIT_RR = 1.50;             // at/above this, full score

    private static final double MAX_BID_ASK_PCT = 0.25;           // 25% of mid = 0 score
    private static final long   MIN_OI = 500L;                    // min open interest per leg for full score
    private static final long   TARGET_OI = 5000L;
    
    // Short-leg execution liquidity (opens only)
    private static final double MAX_SHORT_BID_ASK_PCT = 0.12;   // reject above this
    private static final double GOOD_SHORT_BID_ASK_PCT = 0.08;
    private static final double EXCELLENT_SHORT_BID_ASK_PCT = 0.04;

    private static final long MIN_SHORT_OI = 400L;
    private static final long GOOD_SHORT_OI = 800L;
    private static final long EXCELLENT_SHORT_OI = 2000L;    

    // Weights for the final blend – tweak as you like.
    private static final double W_GEX       = 0.40;
    private static final double W_CREDIT    = 0.20;
    private static final double W_RR        = 0.15;
    private static final double W_IVR       = 0.10;
    private static final double W_DELTA     = 0.10;
    private static final double W_LIQUIDITY = 0.05;

    public Scores score(IronCondorScoringEngine.Inputs in) {
        double gexScore = clamp(in.getGexScore(), 0.0, 1.0);

        double creditScore    = scoreCredit(in.getTotalCredit());
        double rrScore        = scoreRewardRisk(in.getTotalCredit(), in.getMaxLoss());
        double ivrScore       = scoreIvr(in.getIvRank());
        double deltaScore     = scoreDeltas(in.getShortPutDelta(), in.getShortCallDelta());
        double liquidityScore = scoreLiquidity(in.getAvgBidAskPctOfMid(), in.getMinOpenInterest());

        double total =
                W_GEX       * gexScore +
                W_CREDIT    * creditScore +
                W_RR        * rrScore +
                W_IVR       * ivrScore +
                W_DELTA     * deltaScore +
                W_LIQUIDITY * liquidityScore;

        total = clamp(total, 0.0, 1.0);
        
        double executionLiquidityScore = scoreShortLegExecutionLiquidity(
                in.getShortLegBidAskPctOfMid(),
                in.getShortLegOpenInterest()
        );

        // Opens-only equivalence normalization
        double executionModifier = 0.85 + 0.15 * executionLiquidityScore;
        double adjustedTotal = clamp(total * executionModifier, 0.0, 1.0);
        

        return Scores.builder()
                .gexScore(gexScore)
                .creditScore(creditScore)
                .rewardRiskScore(rrScore)
                .ivrScore(ivrScore)
                .deltaScore(deltaScore)
                .liquidityScore(liquidityScore)
                .totalScore(adjustedTotal)
                .build();
    }

    // ---- component scorers --------------------------------------------------

    private double scoreCredit(double totalCredit) {
        if (!Double.isFinite(totalCredit)) {
            return 0.0;
        }
        double s = normalizeLinear(totalCredit, MIN_CREDIT, MAX_CREDIT);
        return clamp(s, 0.0, 1.0);
    }

	private double scoreRewardRisk(double credit, double maxLoss) {
		if (!Double.isFinite(credit) || !Double.isFinite(maxLoss) || maxLoss <= 0.0) {
			return 0.0;
		}
		double rr = (maxLoss > 0 ? credit / maxLoss : 0.0);

		// hard rejection below 0.17
		if (rr < 0.17) {
			return 0.0;
		}

		// normal scoring above threshold
		double s = normalizeLinear(rr, MIN_RR, MAX_RR);
		return clamp(s, 0.0, 1.0);
	}

    /**
     * Reward/risk score (0..1) for a DEBIT vertical.
     * maxProfit = width - debitPaid, maxLoss = debitPaid, R/R = maxProfit / maxLoss.
     *
     * @param debitPaid net debit paid per 1-lot, in the same units as width (e.g. 2.00)
     * @param width     spread width per side (e.g. 5.00)
     */
    public double scoreDebitRewardRisk(double debitPaid, double width) {
        if (!Double.isFinite(debitPaid) || !Double.isFinite(width)) {
            return 0.0;
        }
        if (debitPaid <= 0.0 || width <= 0.0 || debitPaid >= width) {
            return 0.0; // no profit possible if debit >= width
        }
        double rr = (width - debitPaid) / debitPaid;
        double s = normalizeLinear(rr, MIN_DEBIT_RR, MAX_DEBIT_RR);
        return clamp(s, 0.0, 1.0);
    }

    private double scoreIvr(double ivRank) {
        if (!Double.isFinite(ivRank)) {
            return 0.0;
        }
        if (ivRank <= MIN_ACCEPTABLE_IVR) {
            // below this, treat as 0 but still allow GEX to show you the symbol
            return 0.0;
        }
        double s = normalizeLinear(ivRank, MIN_ACCEPTABLE_IVR, MAX_USEFUL_IVR);
        return clamp(s, 0.0, 1.0);
    }

    private double scoreDeltas(double shortPutDelta, double shortCallDelta) {
        if (!Double.isFinite(shortPutDelta) || !Double.isFinite(shortCallDelta)) {
            return 0.0;
        }
        double sp = Math.abs(shortPutDelta);   // use magnitude only
        double sc = Math.abs(shortCallDelta);
        double avg = (sp + sc) / 2.0;

        double diff = Math.abs(avg - TARGET_SHORT_DELTA);
        double ratio = diff / MAX_DELTA_DEVIATION;    // 0 = perfect, 1+ = too far
        double s = 1.0 - clamp(ratio, 0.0, 1.0);
        return s;
    }

    private double scoreLiquidity(double bidAskPctOfMid, long minOi) {
        double spreadScore;
        if (!Double.isFinite(bidAskPctOfMid)) {
            spreadScore = 0.0;
        } else {
            double r = bidAskPctOfMid / MAX_BID_ASK_PCT;
            spreadScore = 1.0 - clamp(r, 0.0, 1.0);
        }

        double oiScore;
        if (minOi <= 0L) {
            oiScore = 0.0;
        } else if (minOi < MIN_OI) {
            oiScore = 0.0;
        } else if (minOi >= TARGET_OI) {
            oiScore = 1.0;
        } else {
            double s = (minOi - MIN_OI) / (double) (TARGET_OI - MIN_OI);
            oiScore = clamp(s, 0.0, 1.0);
        }

        // simple average of both liquidity components
        return (spreadScore + oiScore) / 2.0;
    }
    
    private double scoreShortLegExecutionLiquidity(double bidAskPct, long oi) {
        if (!Double.isFinite(bidAskPct) || oi <= 0L) {
            return 0.0;
        }

        // ---- spread component ----
        double spreadScore;
        if (bidAskPct >= MAX_SHORT_BID_ASK_PCT) {
            spreadScore = 0.0;
        } else if (bidAskPct <= EXCELLENT_SHORT_BID_ASK_PCT) {
            spreadScore = 1.0;
        } else {
            spreadScore = 1.0 - normalizeLinear(
                    bidAskPct,
                    EXCELLENT_SHORT_BID_ASK_PCT,
                    MAX_SHORT_BID_ASK_PCT
            );
        }

        // ---- OI component ----
        double oiScore;
        if (oi < MIN_SHORT_OI) {
            oiScore = 0.0;
        } else if (oi >= EXCELLENT_SHORT_OI) {
            oiScore = 1.0;
        } else {
            oiScore = normalizeLinear(
                    oi,
                    MIN_SHORT_OI,
                    EXCELLENT_SHORT_OI
            );
        }

        // Spread matters slightly more than OI for fills
        return clamp(0.6 * spreadScore + 0.4 * oiScore, 0.0, 1.0);
    }
    

    // ---- helpers ------------------------------------------------------------

    private static double clamp(double v, double lo, double hi) {
        if (v < lo) {
            return lo;
        }
        if (v > hi) {
            return hi;
        }
        return v;
    }

    private static double normalizeLinear(double v, double lo, double hi) {
        if (!Double.isFinite(v)) {
            return 0.0;
        }
        if (hi <= lo) {
            return 0.0;
        }
        if (v <= lo) {
            return 0.0;
        }
        if (v >= hi) {
            return 1.0;
        }
        return (v - lo) / (hi - lo);
    }
}
