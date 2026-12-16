package com.jep.condors.gex.defence;

import com.jep.condors.data.SpreadWithNumbers;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class CondorRiskSnapshot {

    private final String symbol;
    private final int dte;
    private final double underlyingPrice;

    private final IronCondorMonitorResponse.RiskLevel callRisk;
    private final IronCondorMonitorResponse.RiskLevel putRisk;
    private final IronCondorMonitorResponse.RiskLevel overallRisk;

    private final boolean hitTargetProfit;

    /**
     * Ratio of current P/L dollars to opening credit dollars.
     * Examples:
     *  -0.50 = down 50% of opening credit
     *  -1.00 = down 100% of opening credit
     *  +0.50 = up 50% of opening credit
     */
    private final double riskPctOfOpeningCredit;

    /** Truth about what the open position actually contains. */
    private final boolean hasPutSpread;
    private final boolean hasCallSpread;

    /** Best roll candidates (may be null even when the spread exists). */
    private final SpreadWithNumbers rollToPutSpread;
    private final SpreadWithNumbers rollToCallSpread;

    public static CondorRiskSnapshot from(IronCondorMonitorResponse r) {
        return new CondorRiskSnapshot(
                r.getUnderlyingSymbol(),
                r.getDte(),
                r.getCurrentUnderlyingPrice(),
                r.getCallRisk(),
                r.getPutRisk(),
                r.getOverallRisk(),
                r.isHitTargetProfit(),
                r.getRiskPctOfOpeningCredit() == null ? 0.0 : r.getRiskPctOfOpeningCredit(),
                r.isHasPutSpread(),
                r.isHasCallSpread(),
                r.getRollToPutSpread(),
                r.getRollToCallSpread()
        );
    }

    public CondorRiskSnapshot withRiskLevels(
            IronCondorMonitorResponse.RiskLevel callRisk,
            IronCondorMonitorResponse.RiskLevel putRisk,
            IronCondorMonitorResponse.RiskLevel overallRisk
    ) {
        return new CondorRiskSnapshot(
                this.symbol,
                this.dte,
                this.underlyingPrice,
                callRisk,
                putRisk,
                overallRisk,
                this.hitTargetProfit,
                this.riskPctOfOpeningCredit,
                this.hasPutSpread,
                this.hasCallSpread,
                this.rollToPutSpread,
                this.rollToCallSpread
        );
    }

    public boolean hasPutSpread() {
        return hasPutSpread;
    }

    public boolean hasCallSpread() {
        return hasCallSpread;
    }

    public boolean hasPutRollCandidate() {
        return rollToPutSpread != null;
    }

    public boolean hasCallRollCandidate() {
        return rollToCallSpread != null;
    }
}