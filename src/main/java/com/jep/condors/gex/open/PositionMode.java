package com.jep.condors.gex.open;

/**
 * Orthogonal to {@link StrategyMode} (which controls IC-vs-vertical structure).
 * PositionMode controls credit-vs-debit direction:
 *   CREDIT — sell the near leg, buy the far leg (premium received; default, existing behavior).
 *   DEBIT  — buy the near-ATM leg, sell the far-OTM leg (premium paid; new directional mode).
 */
public enum PositionMode {
    CREDIT,
    DEBIT
}
