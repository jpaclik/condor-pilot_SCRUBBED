package com.jep.condors.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.defence.CondorDefenseDecision;
import com.jep.condors.gex.defence.CondorRiskSnapshot;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;

/**
 * Guards the terminal-decision contract of {@link AnalyzeTastyPositions#applyDefenseDecision}.
 *
 * The strategic-defense advisor (gexCondorDefenseAdvisor) must NOT overwrite a close
 * decision that IronCondorMonitor already set for a terminal condition:
 *  - profit target hit, or
 *  - a CRITICAL edge loss (including a structural-drift escalation ACTIONABLE→CRITICAL).
 *
 * Regression context: a CRITICAL edge-loss "CLOSE" was being clobbered on the same slow
 * tick by the advisor's HOLD, so escalations never drove an actual close (DVN #497:
 * escalated CRITICAL 24× at -56% while the surviving decision held it to -156%).
 */
class AnalyzeTastyPositionsDefenseTerminalTest {

    private static CondorRiskSnapshot okSnapshot() {
        // OK risk on both sides → advisor HOLD renders as plain "HOLD" (no GEX veto text).
        return new CondorRiskSnapshot(
                "DVN", 30, 45.0,
                RiskLevel.OK, RiskLevel.OK, RiskLevel.OK,
                false, -0.5,
                true, false,
                null, null);
    }

    @Test
    void criticalEdgeLoss_preservesUpstreamCloseDecision() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setEdgeLost(true);
        resp.setEdgeLossSeverity(EdgeLossSeverity.CRITICAL);
        resp.setSpreadDecisionPut("CLOSE");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).isEqualTo("CLOSE");
    }

    @Test
    void actionableEdgeLoss_isOverwrittenByAdvisor() {
        // ACTIONABLE is NOT terminal — the advisor is still authoritative there.
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setEdgeLost(true);
        resp.setEdgeLossSeverity(EdgeLossSeverity.ACTIONABLE);
        resp.setSpreadDecisionPut("CLOSE");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).isEqualTo("HOLD");
    }

    @Test
    void profitTargetHit_preservesUpstreamDecision() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setHitTargetProfit(true);
        resp.setSpreadDecisionPut("PROFIT_TARGET");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).isEqualTo("PROFIT_TARGET");
    }

    @Test
    void noTerminalCondition_isOverwrittenByAdvisor() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setEdgeLost(false);
        resp.setSpreadDecisionPut("CLOSE");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).isEqualTo("HOLD");
    }

    // ── ACTIONABLE-HOLD limbo: a deep, sustained loss must force a terminal close ──
    // even when the strategic-defense advisor would GEX-veto and HOLD. This is the hole
    // that let DVN #497 bleed -56% -> -156% and C #538 sit for a week to -66%.

    @Test
    void deepLoss_forcesTerminalClose_overridingAdvisorHold() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setCurrentProfitPct(-70f); // past the -60% duration-danger floor
        resp.setSpreadDecisionPut("HOLD");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).startsWith("CLOSE");
        assertThat(resp.getExitTrigger()).isEqualTo(IronCondorMonitorResponse.ExitTrigger.RISK);
    }

    @Test
    void atDeepLossThreshold_forcesTerminalClose() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasCallSpread(true);
        resp.setCurrentProfitPct(-60f); // exactly at the floor
        resp.setSpreadDecisionCall("HOLD");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionCall()).startsWith("CLOSE");
    }

    @Test
    void moderateLoss_isNotForcedClose_advisorStillAuthoritative() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setHasPutSpread(true);
        resp.setCurrentProfitPct(-50f); // above the floor — advisor still decides
        resp.setSpreadDecisionPut("CLOSE");

        AnalyzeTastyPositions.applyDefenseDecision(resp, CondorDefenseDecision.HOLD, okSnapshot());

        assertThat(resp.getSpreadDecisionPut()).isEqualTo("HOLD");
    }
}
