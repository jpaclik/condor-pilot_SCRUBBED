package com.jep.condors.orders;

import com.jep.condors.gex.data.GexBias;

public class CloseOptions {

	public static float profitTargetForDte(int dte) {
	    return profitTargetForDte(dte, null);
	}

	/**
	 * Returns the profit target threshold adjusted for the current GEX regime.
	 *
	 * BULLISH GEX (dealers long gamma → pinning / mean-reversion):
	 *   Edge evaporates quickly once the position is in profit — exit 10% earlier.
	 *
	 * NEUTRAL GEX (low magnitude → directional / trending environment):
	 *   Position needs more room to work — hold 10% longer.
	 *
	 * BEARISH GEX (dealers short gamma → volatile / trending):
	 *   Baseline thresholds unchanged; condor is already at elevated risk.
	 */
	public static float profitTargetForDte(int dte, GexBias gexBias) {
	    float base;
	    if (dte >= 55) {
	        base = 0.55f;
	    } else if (dte >= 45) {
	        base = 0.65f;
	    } else {
	        base = 0.75f;
	    }
	    if (gexBias == GexBias.BULLISH) return base - 0.10f;
	    if (gexBias == GexBias.NEUTRAL) return base + 0.10f;
	    return base; // BEARISH or unknown → no adjustment
	}
	
	public static float maxResidualValueForDte(int dte) {
	    /*
	     * Capital-efficiency exit thresholds.
	     * Remaining spread value (per share) below which
	     * the position should be harvested and capital freed.
	     *
	     * These are NOT profit targets — they are "not worth holding" levels.
	     */

	    if (dte <= 7) {
	        return 0.10f;   // last week: pennies matter
	    }
	    if (dte <= 14) {
	        return 0.20f;
	    }
	    if (dte <= 21) {
	        return 0.25f;
	    }
	    if (dte <= 30) {
	        return 0.30f;
	    }
	    if (dte <= 45) {
	        return 0.40f;
	    }

	    // Far-dated leftovers — still cheap, but give more room
	    return 0.50f;
	}
	
	public static void main( String args[]) {
		int dteValues[] = {2, 7, 9, 14, 17, 25, 45 };
		for (int i = 0; i < dteValues.length; i++) {
	        System.out.println( String.format("DTE of %d gives: %4.2f", dteValues[i], profitTargetForDte( dteValues[i])));
	    }		
	}
}
