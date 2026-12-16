package com.jep.condors.gex.maintain;

public class ComputeL1RollTargets {
	
	/**
	 * L1 width rule:
	 * - Compute current width = |short - long|.
	 * - PUT: roll one width further OTM => both strikes move DOWN by width.
	 * - CALL: roll one width further OTM => both strikes move UP by width.
	 */
	public static RollTargets computeTargets(
	        float shortStrike,
	        float longStrike,
	        boolean isCall
	) {
	    float width = Math.abs(shortStrike - longStrike);

	    if (width <= RollTargets.STRIKE_TOLERANCE) {
	        return null;
	    }

	    float newShort;
	    float newLong;

	    if (isCall) {
	        newShort = shortStrike + width;
	        newLong  = longStrike + width;
	    } else {
	        newShort = shortStrike - width;
	        newLong  = longStrike - width;
	    }

	    return new RollTargets(newShort, newLong, width);
	}

}
