package com.jep.condors.analytics.shadow;

public enum ShadowTradeState {
    ACTIVE,        // Being monitored
    RESOLVED,      // Outcome determined
    INVALIDATED    // Earnings, regime flip, bad data, etc.
}
