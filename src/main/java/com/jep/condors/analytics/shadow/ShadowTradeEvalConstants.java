package com.jep.condors.analytics.shadow;

public final class ShadowTradeEvalConstants {

    private ShadowTradeEvalConstants() {}

    /* ======================
     * Profit classification
     * ====================== */

    // Matches your live behavior: 50–75% profit target
    public static final double PROFIT_TARGET_PCT = 50.0;

    /* ======================
     * Pain thresholds
     * ====================== */

    // "This trade hurt more than we normally tolerate"
    // Roughly equivalent to ~2x credit drawdown
    public static final double STOP_LOSS_PCT = 200.0;

    // "We almost certainly would have intervened"
    public static final double ROLL_PAIN_PCT = 120.0;

    /* ======================
     * Resolution timing
     * ====================== */

    // Stop evaluating once inside this DTE
    public static final int FINAL_EVAL_DTE = 1;

    // Daily evaluation cadence
    public static final int MAX_DATA_GAP_DAYS = 3;

}

