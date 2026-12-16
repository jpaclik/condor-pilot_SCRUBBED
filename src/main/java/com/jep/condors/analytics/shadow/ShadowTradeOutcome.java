package com.jep.condors.analytics.shadow;

public enum ShadowTradeOutcome {

    PROFIT_TARGET_HIT,
    EXPIRED_WORTHLESS,
    PARTIAL_PROFIT,

    MAX_LOSS,
    STOP_LOSS_TRIGGERED,

    WOULD_HAVE_ROLLED,
    EDGE_LOST_EARLY,

    INVALIDATED_EARNINGS,
    INVALIDATED_REGIME,
    INVALIDATED_DATA,

    UNKNOWN
}
