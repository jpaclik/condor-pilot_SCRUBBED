package com.jep.condors.gex.maintain;

import lombok.AllArgsConstructor;

@AllArgsConstructor
public class RollTargets {
	public static final float STRIKE_TOLERANCE = 0.0001f;
	
	final float newShortStrike;
	final float newLongStrike;
	final float width;
}
