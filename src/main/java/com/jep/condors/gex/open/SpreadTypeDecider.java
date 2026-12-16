package com.jep.condors.gex.open;

import java.util.List;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.indicators.PositionTypeRecommender.PositionType;
import com.jep.condors.indicators.PositionTypeRecommender.RecommendationResult;

/**
 * SpreadTypeDecider (GLOBAL OPTIMIZER VERSION — Option B, tuned)
 *
 * This version no longer "decides by rules" and then ranks.
 * Instead it:
 *   - Scores ALL candidate spreads (put, call, IC) on a single axis
 *   - Chooses the structure with the highest expected-return style score
 *
 * For single verticals:
 *   scoreVertical ~ f(rewardRiskRatio, POP, GEX wall, tech bias, delta comfort)
 *
 * For IC:
 *   icScore ~ average(putScore, callScore) * balance * (putConf + callConf) * IC bonus
 */
public class SpreadTypeDecider {

	// Debit scoring (Track 1: expected return on risk). Hard-coded, not knob-profile values.
	private static final double REGIME_SHIFT_K    = 0.15; // max POP shift per unit wall confidence
	private static final double POP_FLOOR         = 0.02;
	private static final double POP_CAP           = 0.98;
	private static final double DISQUALIFIED_SCORE = -1.0; // RR<=0 / non-finite; sorts last

	public enum SpreadDecision {
	    PUT_VERTICAL,
	    CALL_VERTICAL,
	    IRON_CONDOR,
	    DIAGONAL,
	    NONE
	}

    public static class Result {
        public final SpreadDecision decision;
        public final String rationale;
        public final double targetDelta;

        // Global optimizer outputs
        public final double score;
        public final ScoredSpread putSpread;
        public final ScoredSpread callSpread;

        public Result(SpreadDecision decision, String rationale, double targetDelta) {
            this(decision, rationale, targetDelta, 0.0, null, null);
        }

        public Result(
                SpreadDecision decision,
                String rationale,
                double targetDelta,
                double score,
                ScoredSpread putSpread,
                ScoredSpread callSpread
        ) {
            this.decision = decision;
            this.rationale = rationale;
            this.targetDelta = targetDelta;
            this.score = score;
            this.putSpread = putSpread;
            this.callSpread = callSpread;
        }
    }

    // ----------------------------------------------------------------------
    // PUBLIC: GLOBAL OPTIMIZER ENTRY POINT
    // ----------------------------------------------------------------------

    /**
     * Global optimizer for spread type and strikes.
     *
     * @param tech            Technical recommendation (from PositionTypeRecommender)
     * @param putCluster      PUT GEX cluster (may be null)
     * @param callCluster     CALL GEX cluster (may be null)
     * @param signedTotalGex  Regime (signed total GEX)
     * @param spot            Current underlying price (for logging / future use)
     * @param putSpreads      Candidate put verticals (ScoredSpread with isCall() == false)
     * @param callSpreads     Candidate call verticals (ScoredSpread with isCall() == true)
     */
    public Result decide(
            StrategyMode strategyMode,
            RecommendationResult tech,
            GexCluster putCluster,
            GexCluster callCluster,
            double signedTotalGex,
            double spot,
            List<ScoredSpread> putSpreads,
            List<ScoredSpread> callSpreads
    )
    {

        double putConf = putCluster != null ? putCluster.getWallConfidence() : 0.0;
        double callConf = callCluster != null ? callCluster.getWallConfidence() : 0.0;

        PositionType techSignal = tech.type;

        // Weak environment flags
        boolean weakWalls = (putConf < 0.20 && callConf < 0.20);
        boolean weakRegime = Math.abs(signedTotalGex) < 3_000_000.0;
        
        boolean icEnabled = (strategyMode == StrategyMode.IC_ENABLED);

        // ------------------------------------------------------------------
        // 1) Score best PUT vertical
        // ------------------------------------------------------------------
        ScoredSpread bestPut = null;
        double bestPutScore = 0.0;

        if (putSpreads != null) {
            for (ScoredSpread spread : putSpreads) {
                if (spread == null) {
                    continue;
                }
                double score = scoreVertical(spread, techSignal, putConf, false);
                if (score > bestPutScore) {
                    bestPutScore = score;
                    bestPut = spread;
                }
            }
        }

        // ------------------------------------------------------------------
        // 2) Score best CALL vertical
        // ------------------------------------------------------------------
        ScoredSpread bestCall = null;
        double bestCallScore = 0.0;

        if (callSpreads != null) {
            for (ScoredSpread spread : callSpreads) {
                if (spread == null) {
                    continue;
                }
                double score = scoreVertical(spread, techSignal, callConf, true);
                if (score > bestCallScore) {
                    bestCallScore = score;
                    bestCall = spread;
                }
            }
        }

        // ------------------------------------------------------------------
        // 3) Score IC composed of best PUT + best CALL (if both exist)
        //     PATCH: IC only allowed when BOTH walls have sufficient confidence
        // ------------------------------------------------------------------
        double icScore = 0.0;
        ScoredSpread icPut = null;
        ScoredSpread icCall = null;

        // Require both sides to have meaningful wall confidence for an IC
        final double WALL_CONF_THRESHOLD = 0.50;
        boolean icAllowed =
                icEnabled &&
                putConf >= WALL_CONF_THRESHOLD &&
                callConf >= WALL_CONF_THRESHOLD;

        if (bestPut != null && bestCall != null && icAllowed) {
            // Base = average of the two vertical scores
            double baseScore = (bestPutScore + bestCallScore) * 0.5;

            // Encourage more "balanced" ICs: deltas not too lopsided
            double putDelta = Math.abs(bestPut.getShortDelta());
            double callDelta = Math.abs(bestCall.getShortDelta());
            double balancePenalty = 1.0 - Math.abs(putDelta - callDelta); // closer deltas → closer to 1
            if (balancePenalty < 0.5) {
                balancePenalty = 0.5;
            }

            // GEX factor for IC uses both walls; stronger boost than single-leg
            // putConf/callConf are 0.0–1.0, so this can range ~1.0–3.0
            double gexFactor = 1.0 + (putConf + callConf);

            // Extra IC bonus when BOTH walls are genuinely strong
            boolean bothWallsStrong = (putConf >= 0.65 && callConf >= 0.65);
            double icBonus = bothWallsStrong ? 1.15 : 1.0; // +15% when it's a textbook IC setup

            icScore = baseScore * balancePenalty * gexFactor * icBonus;
            icPut = bestPut;
            icCall = bestCall;
        }

        // ------------------------------------------------------------------
        // 4) Penalize all scores harder if walls + regime are weak
        // ------------------------------------------------------------------
        if (weakWalls && weakRegime) {
            bestPutScore *= 0.5;
            bestCallScore *= 0.5;
            icScore *= 0.5;
        }

        // ------------------------------------------------------------------
        // 5) Pick the structure with the highest score
        // ------------------------------------------------------------------
        SpreadDecision decision;
        String rationale;
        double targetDelta;
        double winningScore;
        ScoredSpread chosenPut = null;
        ScoredSpread chosenCall = null;

        if (icScore <= 0.0 && bestPutScore <= 0.0 && bestCallScore <= 0.0) {
            rationale = "No viable candidates after scoring (low R/R, bad deltas, or missing spreads)";
            decision = SpreadDecision.NONE;
            targetDelta = tech.targetShortDelta;
            winningScore = 0.0;
        } else if (icEnabled && icScore >= bestPutScore && icScore >= bestCallScore) {
            decision = SpreadDecision.IRON_CONDOR;
            chosenPut = icPut;
            chosenCall = icCall;
            winningScore = icScore;
            double avgDelta = 0.5 * (Math.abs(icPut.getShortDelta()) + Math.abs(icCall.getShortDelta()));
            targetDelta = avgDelta;

            rationale = String.format(
                    "Global optimizer chose IRON_CONDOR (score=%.3f) using best PUT shortStrike=%.2f and best CALL shortStrike=%.2f; putConf=%.2f callConf=%.2f",
                    icScore,
                    icPut.getShortStrike(),
                    icCall.getShortStrike(),
                    putConf,
                    callConf
            );
        } else if (bestPutScore > 0.0 && bestPutScore >= bestCallScore) {
            decision = SpreadDecision.PUT_VERTICAL;
            chosenPut = bestPut;
            winningScore = bestPutScore;
            targetDelta = Math.abs(bestPut.getShortDelta());

            rationale = String.format(
                    "Global optimizer chose PUT_VERTICAL (score=%.3f, shortStrike=%.2f, Δ=%.3f, putConf=%.2f)",
                    bestPutScore,
                    bestPut.getShortStrike(),
                    bestPut.getShortDelta(),
                    putConf
            );
        } else if (bestCallScore > 0.0) {
            decision = SpreadDecision.CALL_VERTICAL;
            chosenCall = bestCall;
            winningScore = bestCallScore;
            targetDelta = Math.abs(bestCall.getShortDelta());

            rationale = String.format(
                    "Global optimizer chose CALL_VERTICAL (score=%.3f, shortStrike=%.2f, Δ=%.3f, callConf=%.2f)",
                    bestCallScore,
                    bestCall.getShortStrike(),
                    bestCall.getShortDelta(),
                    callConf
            );
        }
        else {
            decision = SpreadDecision.NONE;
            winningScore = 0.0;
            targetDelta = tech.targetShortDelta;
            rationale = "No dominant vertical spread after strategy gating";
        }

        return new Result(
                decision,
                rationale,
                targetDelta,
                winningScore,
                chosenPut,
                chosenCall
        );
    }

    // ----------------------------------------------------------------------
    // PRIVATE HELPERS
    // ----------------------------------------------------------------------

    /**
     * Score a single vertical spread on a global expected-return axis.
     *
     * @param spread           Candidate spread
     * @param techSignal       Technical preferred type
     * @param gexWallStrength  0.0–1.0 wall confidence for this side
     * @param isCall           true if CALL spread, false if PUT spread
     */
    private double scoreVertical(
            ScoredSpread spread,
            PositionType techSignal,
            double gexWallStrength,
            boolean isCall
    ) {
        // Guardrails
        double rr = spread.getRewardRiskRatio();
        if (!Double.isFinite(rr) || rr <= 0.0) {
            return 0.0;
        }

        double shortDelta = Math.abs(spread.getShortDelta());
        if (!Double.isFinite(shortDelta) || shortDelta <= 0.05 || shortDelta >= 0.45) {
            // Ignore ultra-far OTM and dangerously close ITM as candidates.
            return 0.0;
        }

        // Probability of profit proxy
        double pop = 1.0 - shortDelta; // e.g., Δ=0.25 → POP ≈ 0.75

        // GEX factor: 1.0–2.0
        double gexFactor = 1.0 + clamp(gexWallStrength, 0.0, 1.0);

        // Technical bias factor:
        //  - +25% for matching tech direction
        //  - +15% for IC preference (we also use that at IC level)
        double techFactor = 1.0;
        if (!isCall && techSignal == PositionType.PUT_VERTICAL) {
            techFactor += 0.25;
        }
        if (isCall && techSignal == PositionType.CALL_VERTICAL) {
            techFactor += 0.25;
        }
        if (techSignal == PositionType.IRON_CONDOR) {
            techFactor += 0.15;
        }

        // Delta comfort factor:
        //   - Slight bonus for the "sweet spot" 0.18–0.30
        //   - Mild penalty if you're pushing closer to 0.40
        double deltaComfort = 1.0;
        if (shortDelta >= 0.18 && shortDelta <= 0.30) {
            deltaComfort = 1.10; // +10% in the typical premium-selling band
        } else if (shortDelta > 0.35) {
            deltaComfort = 0.9;  // small haircut for very aggressive deltas
        }

        // Soft risk adjustment: prefer high-R/R but gently dampen extreme outliers
        double rrSoft = Math.sqrt(rr); // sqrt keeps ordering but compresses extremes

        return rrSoft * pop * gexFactor * techFactor * deltaComfort;
    }

    /**
     * Expected-return-on-risk score for a DEBIT vertical:
     *   score = POP_adj * RR - (1 - POP_adj)   (== EV / debit, since maxLoss == debit)
     * RR is uncapped; POP is the risk-neutral P(profit) interpolated at the spread's breakeven
     * from the two leg deltas, then nudged by a bounded, gamma-sign-flipped GEX shift. May be
     * negative (a bad trade); the theoretical floor -1.0 = certain total loss of the debit.
     *
     * @param wallConf        0..1 side-wall confidence for the debit's target direction
     * @param signedTotalGex  regime: < 0 (negative gamma) => wall is a magnet toward target
     * @param width           spread width per side (price units)
     */
    public double scoreDebitVertical(ScoredSpread spread, double wallConf, double signedTotalGex, double width) {
        if (spread == null || spread.getShortLeg() == null || spread.getLongLeg() == null) {
            return DISQUALIFIED_SCORE;
        }
        double rr = spread.getRewardRiskRatio();
        if (!Double.isFinite(rr) || rr <= 0.0 || !Double.isFinite(width) || width <= 0.0) {
            return DISQUALIFIED_SCORE;
        }
        double debit = width / (1.0 + rr); // from rewardRiskRatio = (width - debit)/debit

        double pop0 = breakevenPop(spread, debit);
        if (!Double.isFinite(pop0)) {
            return DISQUALIFIED_SCORE;
        }

        boolean favorable = signedTotalGex < 0.0; // negative gamma -> wall acts as a magnet toward target
        double shift = REGIME_SHIFT_K * clamp(wallConf, 0.0, 1.0) * (favorable ? 1.0 : -1.0);
        double pop = clamp(pop0 + shift, POP_FLOOR, POP_CAP);

        return pop * rr - (1.0 - pop);
    }

    /**
     * Risk-neutral P(profit) interpolated at the spread's breakeven from the two leg deltas.
     * PUT debit: breakeven = longStrike - debit; CALL debit: breakeven = longStrike + debit.
     * Because 0 < debit < width, breakeven is strictly between the strikes (no extrapolation).
     * Returns NaN if greeks or strikes are unusable.
     */
    private double breakevenPop(ScoredSpread spread, double debit) {
        if (spread.getLongLeg().getGreeks() == null || spread.getShortLeg().getGreeks() == null) {
            return Double.NaN;
        }
        double kLong  = spread.getLongLeg().getStrike();
        double kShort = spread.getShortLeg().getStrike();
        if (kLong == kShort) {
            return Double.NaN;
        }
        double dLong  = Math.abs(spread.getLongLeg().getGreeks().getDelta());
        double dShort = Math.abs(spread.getShortLeg().getGreeks().getDelta());

        double breakeven = spread.isCall() ? kLong + debit : kLong - debit;
        double frac = (breakeven - kShort) / (kLong - kShort); // in (0,1) for a valid debit
        double pop = dShort + (dLong - dShort) * frac;
        return clamp(pop, 0.0, 1.0);
    }

    /**
     * DEBIT-mode decision. Scores put/call debit verticals with scoreDebitVertical and
     * returns the higher-scoring directional side. CREDIT mode callers use the original decide(...).
     *
     * @param positionMode  must be DEBIT for this overload (carried for call-site clarity)
     * @param strategyMode  retained for symmetry/logging (IC not applicable to debit verticals)
     * @param tech          technical recommendation (may be null on the GEX-driven debit path)
     * @param putGexBias    0..1 directional GEX bias toward a downside (put) target
     * @param callGexBias   0..1 directional GEX bias toward an upside (call) target
     * @param signedTotalGex regime: < 0 (negative gamma) => wall is a magnet toward target
     * @param width         spread width per side
     * @param putDebitSpreads  candidate PUT debit verticals
     * @param callDebitSpreads candidate CALL debit verticals
     */
    public Result decide(
            PositionMode positionMode,
            StrategyMode strategyMode,
            RecommendationResult tech,
            double putGexBias,
            double callGexBias,
            double signedTotalGex,
            double width,
            List<ScoredSpread> putDebitSpreads,
            List<ScoredSpread> callDebitSpreads
    ) {
        ScoredSpread bestPut = null;
        double bestPutScore = 0.0;
        if (putDebitSpreads != null) {
            for (ScoredSpread s : putDebitSpreads) {
                if (s == null) continue;
                double sc = scoreDebitVertical(s, putGexBias, signedTotalGex, width);
                if (sc > bestPutScore) { bestPutScore = sc; bestPut = s; }
            }
        }

        ScoredSpread bestCall = null;
        double bestCallScore = 0.0;
        if (callDebitSpreads != null) {
            for (ScoredSpread s : callDebitSpreads) {
                if (s == null) continue;
                double sc = scoreDebitVertical(s, callGexBias, signedTotalGex, width);
                if (sc > bestCallScore) { bestCallScore = sc; bestCall = s; }
            }
        }

        if (bestPutScore <= 0.0 && bestCallScore <= 0.0) {
            return new Result(SpreadDecision.NONE,
                    "DEBIT: no viable directional debit candidates", 0.0, 0.0, null, null);
        }
        if (bestCallScore >= bestPutScore) {
            return new Result(SpreadDecision.CALL_VERTICAL,
                    String.format("DEBIT CALL_VERTICAL (score=%.3f, soldΔ=%.3f)", bestCallScore, bestCall.getShortDelta()),
                    Math.abs(bestCall.getShortDelta()), bestCallScore, null, bestCall);
        }
        return new Result(SpreadDecision.PUT_VERTICAL,
                String.format("DEBIT PUT_VERTICAL (score=%.3f, soldΔ=%.3f)", bestPutScore, bestPut.getShortDelta()),
                Math.abs(bestPut.getShortDelta()), bestPutScore, bestPut, null);
    }

    private double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }
}
