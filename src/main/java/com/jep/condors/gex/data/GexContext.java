package com.jep.condors.gex.data;

import java.util.Optional;

public record GexContext(

        /* ===============================
         * Raw Regime Magnitude
         * =============================== */

        double signedTotalGex,              // raw, signed
        double absTotalGex,                 // |signedTotalGex|

        /* ===============================
         * Wall Strength (0..1)
         * =============================== */

        double putWallConfidence,           // normalized 0..1
        double callWallConfidence,          // normalized 0..1

        /* ===============================
         * Dominant Wall Metadata
         * =============================== */

        Double dominantPutStrike,
        Double dominantCallStrike,

        Double putWallDistanceRatioSigned,  // (spot - strike)/spot
        Double callWallDistanceRatioSigned, // (strike - spot)/spot

        /* ===============================
         * Cross-type fallback walls (0..1, pre-discounted)
         * Used when no same-type wall exists.
         * e.g. a dominant call cluster protecting put spreads (NFLX).
         * =============================== */

        Double fallbackPutWall,   // call-side cluster that can protect put spreads
        double fallbackPutConf,   // confidence, discounted for cross-type use
        Double fallbackCallWall,  // put-side cluster that can protect call spreads
        double fallbackCallConf,  // confidence, discounted for cross-type use

        /* ===============================
         * Structure
         * =============================== */

        int clusterCount,
        boolean regimeSticky,

        /* ===============================
         * Market microstructure signals
         * Null when option data is insufficient (< 2 options per side).
         * =============================== */

        Double putCallIvSkew,   // avg put midIV / avg call midIV at ~5% OTM
        Double putCallOiRatio   // put OI sum / call OI sum at ~10% OTM

) {

	public GexBias bias() {
	    return GexBias.fromSignedTotal(signedTotalGex);
	}
	
    public boolean hasPutWall() {
        return dominantPutStrike != null;
    }

    public boolean hasCallWall() {
        return dominantCallStrike != null;
    }

    public double dominantWallConfidence() {
        return Math.max(putWallConfidence, callWallConfidence);
    }

    public Optional<String> dominantSide() {
        if (putWallConfidence > callWallConfidence) {
            return Optional.of("PUT");
        }
        if (callWallConfidence > putWallConfidence) {
            return Optional.of("CALL");
        }
        return Optional.empty();
    }
}
