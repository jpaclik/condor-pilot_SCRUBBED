package com.jep.condors.gex.defence;

public enum EdgeLossSeverity {

    /** Early warning — edge degrading but not yet broken */
    WARNING,

    /** Edge loss requires defensive action (roll or close) */
    ACTIONABLE,

    /** Edge fully broken — emergency conditions */
    CRITICAL
}

