package com.jep.condors.gex.data;

public enum GexBias {
    BULLISH,
    BEARISH,
    NEUTRAL;

    public static GexBias fromSignedTotal(double signedTotalGex) {

        double abs = Math.abs(signedTotalGex);

        // Keep your dead-zone threshold consistent
        if (abs < 1_000_000.0) {
            return NEUTRAL;
        }

        return signedTotalGex > 0.0
                ? BULLISH
                : BEARISH;
    }
}
