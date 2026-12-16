package com.jep.condors.gex.search.stage.buildspreads;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.search.stage.support.KnobProfileDirection;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;

@Component
public final class BuildSpreadKnobs implements KnobProvider {

    private static final String STAGE = "build-spread-candidates";

    private BuildSpreadKnobs() {}

    public static final TuningKnobDefinition<Double> MIN_SPREAD_WIDTH =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minSpreadWidth",
                    "Minimum spread width in dollars. Narrow spreads are prone to slippage that exceeds max risk. " +
                    "2.5-wide spreads are excluded from all options — 5.0 is the floor even in aggressive mode.",
                    List.of(5.0, 7.5, 10.0),
                    5.0,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_CREDIT_PER_WIDTH =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minCreditPerWidth",
                    "Minimum credit per dollar of spread width",
                    List.of(0.05, 0.06, 0.08, 0.10),
                    0.08,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_ABSOLUTE_CREDIT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minAbsoluteCredit",
                    "Minimum absolute credit",
                    List.of(0.10, 0.15, 0.20, 0.25),
                    0.20,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_OTM_PCT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minOtmPct",
                    "Minimum percent OTM for short strike",
                    List.of(5.0, 6.0, 7.0, 8.0),
                    6.0,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> STRUCTURE_WEIGHT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "structureWeight",
                    "Structure score weight (policyScore)",
                    List.of(0.35, 0.40, 0.45, 0.50),
                    0.45,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> ECON_WEIGHT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "econWeight",
                    "Economic score weight",
                    List.of(0.20, 0.25, 0.30),
                    0.30,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> GEX_WEIGHT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "gexWeight",
                    "GEX structural safety weight (containment + wall confidence + alignment). " +
                    "No-wall symbols now produce real gexRisk via ATR containment + IV skew + OI ratio " +
                    "(capped ~0.45 vs ~0.88 for anchored), so higher weight meaningfully differentiates quality.",
                    List.of(0.20, 0.25, 0.30, 0.35),
                    0.30,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Integer> MAX_SPREADS_PER_SYMBOL =
            TuningKnobDefinition.intKnob(
                    STAGE,
                    "maxSpreadsPerSymbol",
                    "Maximum spreads retained per symbol",
                    List.of(1, 2, 3),
                    2,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_PRICE_TO_WALL_PCT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minPriceToWallPct",
                    "Minimum gap between spot and the GEX wall as a fraction of spot. " +
                    "Blocks candidates where price is already near or through the wall. " +
                    "0.0 disables the check.",
                    List.of(0.0, 0.01, 0.02, 0.03),
                    0.02,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_SHORT_THETA =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minShortTheta",
                    "Minimum absolute daily theta of the short leg. " +
                    "Rejects spreads where time decay earned is too slow to justify the trade. " +
                    "E.g. 0.02 means short leg must decay at least $2/day per contract. " +
                    "0.0 disables the check.",
                    List.of(0.0, 0.02, 0.03, 0.05),
                    0.02,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> TECH_WEIGHT =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "techWeight",
                    "Momentum alignment score weight (MACD direction × ADX strength vs spread side). " +
                    "Rewards spreads where MACD histogram confirms the directional bias. " +
                    "Penalizes spreads where momentum opposes the position (e.g. bearish MACD on a put spread). " +
                    "Weak ADX dampens the signal; strong ADX amplifies it.",
                    List.of(0.0, 0.10, 0.15, 0.20),
                    0.15,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_THETA_VEGA_RATIO =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "minThetaVegaRatio",
                    "Minimum ratio of net spread theta benefit to net spread vega exposure. " +
                    "Filters out spreads where vol risk dwarfs the decay earned — a 'vol risk trap'. " +
                    "Computed as: (|shortTheta| - |longTheta|) / (shortVega - longVega). " +
                    "0.0 disables the check.",
                    List.of(0.0, 0.03, 0.05, 0.08),
                    0.04,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MAX_SHORT_DELTA =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "maxShortDelta",
                    "Maximum absolute delta on the short leg. " +
                    "Rejects strikes that are too close to spot regardless of OTM%. " +
                    "OTM% alone is a poor delta proxy when IV is elevated. " +
                    "Set to 0.0 manually to disable (not a profile option).",
                    List.of(0.20, 0.25, 0.28, 0.30),
                    0.28,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Whether to apply the macro-event proximity score haircut and OTM floor lift.
     * 1.0 = enabled (default for all base and GEX profiles).
     * 0.0 = disabled — set automatically for ECON_* profiles, where proximity to a
     * macro event is the reason for the search, not a reason to suppress candidates.
     */
    public static final TuningKnobDefinition<Double> MACRO_PROXIMITY_PENALTY_ENABLED =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "macroProximityPenaltyEnabled",
                    "1.0 = apply macro-event proximity score haircut and OTM lift. 0.0 = bypass (used by ECON profiles).",
                    null,
                    1.0,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * CPI-proximity entry blackout for the ECON window (T-3 → T-0).
     * 0.0 = disabled. N = the FilterCpiBlackout stage suppresses ALL candidates when a
     * CPI print is 0..N calendar days away. Seeded to 3.0 for ECON_* profiles
     * (KnobProfileInitializer.ECON_WEIGHT_OVERRIDES); left at 0.0 for GEX/base, so the
     * blackout is ECON-only. FOMC/NFP are deliberately NOT gated.
     * Basis: 2026-07-10 backtest — PUT verticals entered 0-3 days before CPI: 70% win /
     * +1.3% RoR vs 76% / +4.5% clean; FOMC-imminent was a null.
     */
    public static final TuningKnobDefinition<Double> CPI_BLACKOUT_DAYS =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "cpiBlackoutDays",
                    "CPI-proximity entry blackout (ECON window). 0 = off; N = suppress all candidates when CPI is 0..N days away.",
                    null,
                    0.0,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Multiplier applied to the blended score of UNANCHORED spreads when the macro
     * environment is high-VIX (>= 66th percentile). Without a GEX wall, spreads have
     * weaker structural backing; in a high-VIX regime that gap in protection is more
     * consequential. 1.0 = disabled (no additional penalty).
     */
    public static final TuningKnobDefinition<Double> HIGH_VIX_UNANCHORED_PENALTY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "highVixUnanchoredPenalty",
                    "Blended score multiplier for UNANCHORED spreads when macro VIX >= 66th pct. 1.0 = disabled.",
                    List.of(0.60, 0.75, 1.00),
                    0.75,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Window-level IVR environment gate.
     * When enabled (1.0) and the median IVR across loaded symbols is LOW (< 30th percentile),
     * no candidates are generated and the stage reports GATED.
     * The per-candidate LOW_IVR_PENALTY still applies when this gate is disabled or when
     * the environment is MID but individual symbols happen to be LOW.
     * 0.0 = disabled.
     */
    public static final TuningKnobDefinition<Double> IVR_ENVIRONMENT_GATE =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "ivrEnvironmentGate",
                    "1.0 = block all candidates when median IVR across watchlist is LOW. 0.0 = disabled.",
                    List.of(0.0, 1.0),
                    1.0,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Multiplier applied to the blended score when IVR bucket is LOW.
     * Selling credit in a low-vol environment produces thin premiums with elevated vega
     * risk — if the position moves against you, IV expansion accelerates the loss beyond
     * the directional move alone. 1.0 = disabled.
     */
    public static final TuningKnobDefinition<Double> LOW_IVR_PENALTY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "lowIvrPenalty",
                    "Blended score multiplier when IVR bucket is LOW. 1.0 = disabled.",
                    List.of(0.80, 0.85, 0.90, 1.00),
                    0.88,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Multiplier applied when GEX directional bias is adverse for the spread side:
     * BULLISH GEX on a call spread, or BEARISH GEX on a put spread.
     * Adverse bias means market gamma pressure is pushing price toward the short strike —
     * the spread is swimming against the GEX current even when a wall exists.
     * Not applied to iron condors (neutral on direction). 1.0 = disabled.
     */
    public static final TuningKnobDefinition<Double> ADVERSE_GEX_BIAS_PENALTY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "adverseGexBiasPenalty",
                    "Blended score multiplier when GEX bias is adverse for the spread side. 1.0 = disabled.",
                    List.of(0.80, 0.85, 0.90, 1.00),
                    0.88,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Additional multiplier applied specifically to CALL_VERTICAL + BULLISH GEX,
     * stacked on top of adverseGexBiasPenalty. Applied because call spreads in
     * sustained bullish GEX fight the trend even when a call wall exists:
     * T+2 analysis (2026-05-25) showed 92% stop rate on early-deteriorating cohort
     * and 60% on the stable cohort — both materially worse than the 71% baseline.
     * Combined effective penalty at default: 0.88 × 0.90 = 0.79.
     * 1.0 = disabled.
     */
    public static final TuningKnobDefinition<Double> CALL_BULLISH_GEX_EXTRA_PENALTY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "callBullishGexExtraPenalty",
                    "Extra blended score multiplier for CALL_VERTICAL in BULLISH GEX, stacked on adverseGexBiasPenalty. 1.0 = disabled.",
                    List.of(0.85, 0.90, 0.95, 1.00),
                    0.90,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Penalty multiplier for PUT_VERTICAL + BULLISH GEX when call wall confidence is weak.
     * Candidates with callConf=0 are hard-blocked by G5 in FilterRegimeConflicts.
     * This fires for the 0.01–0.49 range (weak but nonzero call wall).
     * Data (2026-06-13, n=6 weak-wall): 50% stop rate, avg +9.7% P&L vs 14.3% / +18.5% for strong wall.
     * 1.0 = disabled.
     */
    public static final TuningKnobDefinition<Double> PUT_BULLISH_WEAK_CALL_WALL_PENALTY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "putBullishWeakCallWallPenalty",
                    "Blended score multiplier for PUT_VERTICAL in BULLISH GEX when call wall confidence is weak (< threshold). 1.0 = disabled.",
                    List.of(0.75, 0.80, 0.85, 0.90, 1.00),
                    0.85,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    /**
     * Call wall confidence threshold for PUT_BULLISH_WEAK_CALL_WALL_PENALTY.
     * Penalty fires when gex.callWallConfidence() is below this value.
     * G5 hard-blocks callConf=0 so only the (0, threshold) range is affected here.
     */
    public static final TuningKnobDefinition<Double> WEAK_CALL_WALL_THRESHOLD =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "weakCallWallThreshold",
                    "Call wall confidence threshold for PUT_BULLISH_WEAK_CALL_WALL_PENALTY. Penalty fires when callConf < this value.",
                    List.of(0.40, 0.45, 0.50, 0.55),
                    0.50,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    /**
     * Dark-launch switch for the DEBIT spread hybrid mode (directional debit verticals
     * emitted when the regime's directional credit side is guardrail-blocked).
     * 1.0 = emit debit candidates (paper accounts only); 0.0 = disabled (default).
     * Kept OFF until the proposal prerequisites (paper end-to-end verified, regime signal
     * validated) are met and the DebitSpreadMonitor defense path is live.
     */
    public static final TuningKnobDefinition<Double> DEBIT_MODE_ENABLED =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "debitModeEnabled",
                    "1.0 = emit directional debit-spread candidates when credit is regime-blocked (paper only). 0.0 = disabled (default).",
                    List.of(0.0, 1.0),
                    0.0,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );
}