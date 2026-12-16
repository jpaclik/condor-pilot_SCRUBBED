package com.jep.condors.gex.maintain;

public enum RollMode {

    /** Roll to new strikes within the current expiration (existing behaviour). */
    STRIKE_ONLY,

    /** Roll to the same strikes at the next monthly expiration. */
    DATE_ONLY,

    /** Roll to new strikes AND the next monthly expiration. */
    STRIKE_AND_DATE
}
