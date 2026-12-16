package com.jep.condors.gex.defence;

/**
 * Sign-interpretation for DEBIT position accounting.
 *
 * Per the debit-spread proposal, {@code OrderTxsContainer} is NOT changed — it stores raw
 * transaction spread prices. A CREDIT opening records a positive net (premium received); a
 * DEBIT opening records a NEGATIVE net (premium paid), since the Phase 1b builder sets
 * {@code spreadFee = -debit}. The sign interpretation lives here / in the monitor, read at
 * monitor time from the position mode — the container remains direction-agnostic.
 *
 * All values are "spread price" units (per the credit monitor's convention); ×100 = dollars.
 */
public final class DebitAccounting {

    private DebitAccounting() {}

    /** A debit opening is a negative net spread price (premium paid). */
    public static boolean isDebitOpening(double openingSpreadPrice) {
        return openingSpreadPrice < 0.0;
    }

    /** Positive debit cost basis (the max loss) from the raw opening spread price; 0 if not a debit. */
    public static double entryDebitCost(double openingSpreadPrice) {
        return openingSpreadPrice < 0.0 ? -openingSpreadPrice : 0.0;
    }

    /**
     * Debit P&L in dollars: profit when the current mark exceeds the debit paid.
     * Inverse of the credit formula {@code 100 * (entry - mark)}.
     *
     * @param openingSpreadPrice raw container opening price (negative for a debit)
     * @param currentMarkTotal   current spread mark in the same units
     */
    public static double profitDollars(double openingSpreadPrice, double currentMarkTotal) {
        double debit = entryDebitCost(openingSpreadPrice);
        return 100.0 * (currentMarkTotal - debit);
    }
}
