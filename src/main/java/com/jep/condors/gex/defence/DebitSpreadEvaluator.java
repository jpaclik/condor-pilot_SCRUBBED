package com.jep.condors.gex.defence;

import org.springframework.stereotype.Component;

/**
 * Pure decision core for DEBIT vertical positions — the directional inverse of the credit
 * iron-condor logic in {@link IronCondorMonitor}.
 *
 * Credit assumptions inverted here:
 *   - P&L: profit when the spread MARK rises above the DEBIT paid (credit profits when mark falls).
 *   - Profit target: spread value >= 2x debit paid, OR the underlying has passed the sold strike
 *     (credit targets a fraction of credit collected).
 *   - DTE gate: at <= 21 DTE with the underlying NOT at target, close to stop theta eating the
 *     remaining value (credit closes when profitable at <= 21 DTE to avoid gamma).
 *   - Stalled-duration timer replaces the credit P&L-duration loss floor (the primary debit
 *     failure mode is a move that does not arrive fast enough, not a slow cumulative bleed).
 *   - No ROLL and no ECON_EVENT_CLOSE (both credit-only mechanics).
 *
 * Plain @Component with no dependencies — Spring-injectable and directly new-able in tests.
 */
@Component
public class DebitSpreadEvaluator {

    public enum Decision { HOLD, PROFIT_TARGET, CLOSE_DTE, CLOSE_STALLED }

    /** Take profit when the spread mark reaches this multiple of the debit paid. */
    public static final double PROFIT_TARGET_MULTIPLE = 2.0;
    /** DTE at/below which a debit not at target is closed to stop theta bleed. */
    public static final int DTE_GATE = 21;

    /** Profit in dollars: 100 * (mark - debit) * contracts. */
    public double profitDollars(double entryDebitPerContract, double markPerContract, int contracts) {
        return 100.0 * (markPerContract - entryDebitPerContract) * contracts;
    }

    /** Profit as a percent of the debit paid (the max loss). 0 on bad data. */
    public double profitPct(double entryDebitPerContract, double markPerContract) {
        if (!(entryDebitPerContract > 0.0) || !Double.isFinite(markPerContract)) {
            return 0.0;
        }
        return (markPerContract - entryDebitPerContract) / entryDebitPerContract * 100.0;
    }

    /** True once the underlying has reached/passed the sold (target) strike. */
    public boolean passedSoldStrike(double currentSpot, double soldStrike, boolean isCall) {
        return isCall ? currentSpot >= soldStrike : currentSpot <= soldStrike;
    }

    /**
     * Fraction of the entry-spot-to-sold-strike distance the underlying has covered.
     * 0 = no progress, 1 = reached the sold strike. May be negative (moved away).
     */
    public double directionalProgress(double entrySpot, double currentSpot, double soldStrike, boolean isCall) {
        double span = isCall ? (soldStrike - entrySpot) : (entrySpot - soldStrike);
        if (!(Math.abs(span) > 0.0)) {
            return 0.0;
        }
        double moved = isCall ? (currentSpot - entrySpot) : (entrySpot - currentSpot);
        return moved / span;
    }

    /**
     * Exit decision for a debit vertical. Precedence:
     *   PROFIT_TARGET (mark >= 2x debit OR underlying passed sold strike)
     *   > CLOSE_STALLED (no directional progress for >= threshold minutes)
     *   > CLOSE_DTE (<= 21 DTE and not at target — stop theta bleed)
     *   > HOLD.
     */
    public Decision decide(
            double markPerContract,
            double entryDebitPerContract,
            double currentSpot,
            double soldStrike,
            boolean isCall,
            int dte,
            long stalledMinutes,
            long stalledThresholdMinutes
    ) {
        if (!(entryDebitPerContract > 0.0)) {
            return Decision.HOLD; // bad/missing entry data — never act on it
        }

        boolean passed = passedSoldStrike(currentSpot, soldStrike, isCall);
        if (passed || markPerContract >= PROFIT_TARGET_MULTIPLE * entryDebitPerContract) {
            return Decision.PROFIT_TARGET;
        }
        if (stalledThresholdMinutes > 0 && stalledMinutes >= stalledThresholdMinutes) {
            return Decision.CLOSE_STALLED;
        }
        if (dte <= DTE_GATE) {
            return Decision.CLOSE_DTE; // near expiry and not at target
        }
        return Decision.HOLD;
    }
}
