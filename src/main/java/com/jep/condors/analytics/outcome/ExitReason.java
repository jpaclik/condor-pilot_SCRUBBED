package com.jep.condors.analytics.outcome;

public enum ExitReason {
    PROFIT_TARGET,
    PROFIT_TARGET_EXECUTION_ESCALATED,
    STOP_LOSS,
    MAX_LOSS_AVOIDANCE,
    ROLL_EXHAUSTION,
    EXPIRED_WORTHLESS,
    MANUAL,
    SYSTEM_FORCED,
    CAPITAL_EXIT,
    /** Position was panic-closed via the Emergency Close panel. */
    EMERGENCY_CLOSE
}
