package com.jep.condors.analytics.shadow;

/**
 * Pure P&L-percent calculator for shadow trades, mode-aware.
 *
 *   CREDIT: profit when the spread value FALLS below the entry credit — (entry - current) / entry.
 *   DEBIT:  profit when the spread value RISES above the entry debit  — (current - entry) / entry.
 *
 * The two are sign-mirror images for the same value move. Entry is the first observed daily
 * spread value (credit received or debit paid, both stored as a positive spread price).
 */
public final class ShadowPnlCalculator {

    private ShadowPnlCalculator() {}

    public static double pnlPct(boolean debit, double entry, double current) {
        if (entry <= 0.0) {
            return 0.0;
        }
        return debit
                ? (current - entry) / entry * 100.0
                : (entry - current) / entry * 100.0;
    }
}
