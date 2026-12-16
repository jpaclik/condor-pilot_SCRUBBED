package com.jep.condors.indicators;

import java.util.Objects;

/**
 * Minimal, dependency-free intraday decision helper for vertical spreads.
 * Use when your short-leg delta hits a trigger (e.g., 0.25/0.30).
 *
 * Inputs you likely already have/reuse:
 *  - shortDelta (current), targetDelta (desired after roll)
 *  - debitToClose (>=0), debitToRoll (can be <0 if credit), spreadWidth
 *  - intraday ADX(14 on 5/15m), RSI(14 on 5/15m), and optional band/ATR hints
 *
 * Output: Decision {ROLL, CLOSE, HOLD} + rationale + confidence (0..1)
 */
public final class SpreadDecisionIntraday {

    private SpreadDecisionIntraday() {}

    public enum Side { PUT, CALL }
    public enum Decision { ROLL, CLOSE, HOLD }

    public static final class Inputs {
        public Side   side;             // PUT or CALL spread
        public double shortDelta;       // current short-leg delta (signed from feeds); e.g., -0.28 for puts, +0.28 for calls
        public double targetDelta;      // desired magnitude after roll, e.g., 0.20
        public double debitToClose;     // always >= 0
        public double debitToRoll;      // can be negative (credit)
        public double spreadWidth;      // dollars, e.g., 10 for $10-wide

        // Intraday technicals (5m/15m recommended)
        public double adx;              // 0..100 (Wilder)
        public double rsi;              // 0..100 (use 14 on 15m for decision)
        public boolean touchedLowerBand; // last few bars poked lower BB (PUT context)
        public boolean touchedUpperBand; // last few bars poked upper BB (CALL context)
        public boolean bandsWidening;   // band width increasing (vol expansion)
        public boolean atrRising;       // intraday ATR rising vs recent

        // Optional context
        public Double ivRankPct;        // 0..100 (if you have it intraday)
        public boolean nearingEOD;      // risk-off if true
    }

    public static final class Result {
        public final Decision decision;
        public final double confidence;     // 0..1
        public final double suggestedNewShortDelta; // usually targetDelta when rolling
        public final String rationale;

        public Result(Decision decision, double confidence, double suggestedNewShortDelta, String rationale) {
            this.decision = Objects.requireNonNull(decision);
            this.confidence = Math.max(0, Math.min(1, confidence));
            this.suggestedNewShortDelta = suggestedNewShortDelta;
            this.rationale = rationale;
        }
    }

    // --------- Tunables (keep modest) --------------------------------------

    private static final double ADX_STRONG   = 25.0;  // trend continuation risk
    private static final double ADX_WEAK     = 20.0;  // choppy/mean-revert friendly
    private static final double RSI_OS_PUT   = 30.0;  // oversold for puts
    private static final double RSI_OB_CALL  = 70.0;  // overbought for calls

    // Economics
    private static final double MIN_DELTA_IMPROVE     = 0.06; // roll must cut ≥ 6 delta points
    private static final double MAX_ROLLCOST_VS_CLOSE = 0.60; // roll debit ≤ 60% of close debit is "reasonable"
    private static final double MAX_CLOSE_FRAC        = 0.35; // close only if debit ≤ 35% of spread width (cheap to close)

    // Decision hygiene
    private static final double DELTA_TOL       = 0.02; // within 2 delta pts = "at target"
    private static final double TESTED_PAD      = 0.05; // considered "tested" if >= target + 0.05
    private static final double MIN_ACT_SCORE   = 0.55; // confidence floor; else HOLD

    // Confidence shaping
    private static final double BASE_CONF = 0.55;

    // -----------------------------------------------------------------------

    public static Result evaluate(Inputs in) {
        // Basic sanity/defaults
        if (in == null) return new Result(Decision.HOLD, 0.0, Double.NaN, "No inputs");

        // Normalize deltas (use magnitude for logic; keeps puts/calls consistent)
        final double absShortDelta = Math.abs(in.shortDelta);
        final double deltaErr      = Math.abs(absShortDelta - in.targetDelta);      // how far from target we are
        final double dImprove      = Math.max(0.0, absShortDelta - in.targetDelta); // potential improvement if we roll to target

        final double rollCost  = in.debitToRoll;
        final double closeCost = Math.max(0.0, in.debitToClose);
        final double costRatio = (closeCost <= 0.0) ? Double.POSITIVE_INFINITY : Math.max(0.0, rollCost / closeCost);

        // Regime flags
        final boolean strongTrend = in.adx >= ADX_STRONG;
        final boolean weakTrend   = in.adx <= ADX_WEAK;

        // Exhaustion / extension
        final boolean putExhaustion  = (in.rsi <= RSI_OS_PUT) || (in.touchedLowerBand && !in.bandsWidening);
        final boolean callExhaustion = (in.rsi >= RSI_OB_CALL) || (in.touchedUpperBand && !in.bandsWidening);
        final boolean exhaustion = (in.side == Side.PUT) ? putExhaustion : callExhaustion;

        // Expansion risk (hard to fight)
        final boolean expansion = in.bandsWidening || in.atrRising;

        // Tested vs. near target
        final boolean testedPut  = (in.side == Side.PUT)  && (absShortDelta >= in.targetDelta + TESTED_PAD);
        final boolean testedCall = (in.side == Side.CALL) && (absShortDelta >= in.targetDelta + TESTED_PAD);
        final boolean testedSide = testedPut || testedCall;

        // Economics (is the roll meaningfully cheaper + gives real relief?)
        final boolean rollGivesRelief   = dImprove >= MIN_DELTA_IMPROVE;
        final boolean rollReasonableCost= rollCost <= 0.0 || costRatio <= MAX_ROLLCOST_VS_CLOSE;

        // Close only if cheap and we're basically at target (and not tested)
        final boolean cheapToClose = closeCost <= (MAX_CLOSE_FRAC * in.spreadWidth);
        final boolean closeSetup   = (!testedSide) && (deltaErr <= DELTA_TOL) && cheapToClose;

        // EOD risk dampens roll appetite
        final double eodPenalty = in.nearingEOD ? 0.10 : 0.0;

        // --- Scoring ---
        double rollScore = 0.0, closeScore = 0.0;

        // Roll economics (dominant)
        if (rollGivesRelief && rollReasonableCost) {
            rollScore += 0.35;
            // more relief -> more score
            rollScore += 0.20 * Math.min(1.0, dImprove / 0.10); // scale: 0..+0.20
            // cheaper vs closing -> more score
            if (rollCost <= 0) rollScore += 0.25; // credit to roll is great
            else               rollScore += 0.15 * Math.max(0.0, (MAX_ROLLCOST_VS_CLOSE - costRatio) / MAX_ROLLCOST_VS_CLOSE);
        }

        // Trend/momentum context
        if (weakTrend && exhaustion) {
            rollScore += 0.25; // mean reversion likely -> roll okay
        }
        if (strongTrend && expansion) {
            closeScore += 0.30; // trend continuation with expansion -> close favored
        }
        
        // Mild roll bias when tested + RSI extreme (works even if trend is strong)
        if (testedSide) {
            boolean rsiExtreme = (in.side == Side.PUT)  ? (in.rsi <= RSI_OS_PUT)
                               : (in.side == Side.CALL) ? (in.rsi >= RSI_OB_CALL)
                               : false;
            if (rsiExtreme) {
                rollScore += 0.15;                  // baseline bias to roll
                if (strongTrend || expansion) {
                    rollScore += 0.10;              // extra when the move is active
                }
            }
        }

        // RSI only (when trend is ambiguous)
        if (!strongTrend && !weakTrend) {
            if (exhaustion) rollScore += 0.10; else closeScore += 0.10;
        }

        // IV rank (optional small nudge)
        if (in.ivRankPct != null) {
            double ivr = in.ivRankPct.doubleValue();
            if (ivr >= 40) rollScore += 0.05; // selling/rolling more attractive in higher IVR
            if (ivr < 15)  closeScore += 0.05; // low IVR makes rolls less attractive (narrow credits)
        }

        // Close gate (replaces the old unconditional fallback)
        if (closeSetup) {
            // small confidence; we only close when it's cheap and we're already at target
            closeScore += 0.60 - Math.min(deltaErr / DELTA_TOL, 1.0) * 0.30;
        }

        // EOD penalty
        rollScore = Math.max(0, rollScore - eodPenalty);

        // --- Decision with confidence floor ---
        Decision decision;
        double confidence;

        double best = Math.max(rollScore, closeScore);
        if (best < MIN_ACT_SCORE) {
            decision = Decision.HOLD;
            confidence = 0.50;
        } else if (rollScore >= closeScore) {
            decision = Decision.ROLL;
            confidence = Math.min(1.0, BASE_CONF + (rollScore - closeScore));
        } else {
            decision = Decision.CLOSE;
            confidence = Math.min(1.0, BASE_CONF + (closeScore - rollScore));
        }

        // Rationale (compact, readable) — note: Δ reflects potential improvement (magnitude-based)
        StringBuilder why = new StringBuilder();
        why.append("side=").append(in.side)
           .append(", delta ").append(fmt(in.shortDelta)).append("→").append(fmt(in.targetDelta))
           .append(" (Δ=").append(fmt(dImprove)).append(")")
           .append(", roll").append(in.debitToRoll < 0 ? "Credit=" : "Debit=")
           .append(money(in.debitToRoll))
           .append(", closeDebit=").append(money(closeCost))
           .append(pctOfWidth(closeCost, in.spreadWidth))
           .append(", ADX=").append(fmt(in.adx))
           .append(", RSI=").append(fmt(in.rsi));

        if (in.side == Side.PUT && in.touchedLowerBand) why.append(", lowerBandTouch");
        if (in.side == Side.CALL && in.touchedUpperBand) why.append(", upperBandTouch");
        if (in.bandsWidening) why.append(", bandsWidening");
        if (in.atrRising)     why.append(", ATR↑");
        if (in.ivRankPct != null) why.append(", IVR=").append(fmt(in.ivRankPct));
        if (in.nearingEOD)    why.append(", nearEOD");

        why.append(" | rollScore=").append(fmt(rollScore))
           .append(", closeScore=").append(fmt(closeScore));
        // Optional: append confidence if you want it in the string:
        why.append(", conf=").append(fmt(confidence));

        double suggestedNew = (decision == Decision.ROLL) ? in.targetDelta : Double.NaN;
        return new Result(decision, confidence, suggestedNew, why.toString());
    }

	// --- helpers ---
	// Keep sign; show cents; e.g., -0.25 -> "$-0.25" (credit), 0.52 -> "$0.52"
	// (debit)
	private static String money(double dollars) {
		if (Double.isNaN(dollars) || Double.isInfinite(dollars))
			return "$NaN";
		return String.format("$%.2f", dollars);
	}

	// Optional: show percentage of spread width
	private static String pctOfWidth(double dollars, double spreadWidth) {
		if (spreadWidth <= 0)
			return "";
		double pct = 100.0 * Math.max(0.0, dollars) / spreadWidth; // percent is inherently ≥0
		return String.format(" (%.0f%% of width)", pct);
	}

	private static String fmt(double v) {
		if (Double.isNaN(v) || Double.isInfinite(v))
			return "NaN";
		return String.format("%.2f", v);
	}
}
