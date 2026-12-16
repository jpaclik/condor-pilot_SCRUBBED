package com.jep.condors.gex.defence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.open.PositionMode;

class DebitMonitorResponseMapperTest {

    private final DebitMonitorResponseMapper mapper = new DebitMonitorResponseMapper();

    private DebitSpreadMonitor.DebitMonitorResult result(DebitSpreadEvaluator.Decision d) {
        return new DebitSpreadMonitor.DebitMonitorResult(d, 150.0, 75.0, 0.6, 0L);
    }

    @Test
    void mapsModeAndCoreFields_callDebit() {
        IronCondorMonitorResponse r = mapper.toResponse(
                123, "ABC", "2026-08-21", 40, /*isCall*/true,
                106.0, result(DebitSpreadEvaluator.Decision.HOLD));

        assertThat(r.getPositionMode()).isEqualTo(PositionMode.DEBIT);
        assertThat(r.getPositionId()).isEqualTo(123);
        assertThat(r.getUnderlyingSymbol()).isEqualTo("ABC");
        assertThat(r.getExpDate()).isEqualTo("2026-08-21");
        assertThat(r.getDte()).isEqualTo(40);
        assertThat(r.isHasCallSpread()).isTrue();
        assertThat(r.isHasPutSpread()).isFalse();
        assertThat(r.getCurrentUnderlyingPrice()).isEqualTo(106.0f);
        assertThat(r.getCurrentProfitDollars()).isCloseTo(150.0, within(0.001));
        assertThat(r.getCurrentProfitPct()).isCloseTo(75.0, within(0.001));
        assertThat(r.getSpreadDecisionCall()).isEqualTo("HOLD");
    }

    @Test
    void profitTargetSetsHitTargetAndDecision() {
        IronCondorMonitorResponse r = mapper.toResponse(
                1, "ABC", "2026-08-21", 30, true, 111.0,
                result(DebitSpreadEvaluator.Decision.PROFIT_TARGET));
        assertThat(r.isHitTargetProfit()).isTrue();
        assertThat(r.getExitTrigger()).isEqualTo(IronCondorMonitorResponse.ExitTrigger.PROFIT_TARGET);
        assertThat(r.getSpreadDecisionCall()).isEqualTo("PROFIT_TARGET");
    }

    @Test
    void closeStalledAndCloseDte_mapToCloseText_putDebit() {
        IronCondorMonitorResponse stalled = mapper.toResponse(
                2, "ABC", "2026-08-21", 35, /*isCall*/false, 95.0,
                result(DebitSpreadEvaluator.Decision.CLOSE_STALLED));
        assertThat(stalled.isHasPutSpread()).isTrue();
        assertThat(stalled.getSpreadDecisionPut()).isEqualTo("CLOSE (STALLED)");
        assertThat(stalled.getExitTrigger()).isEqualTo(IronCondorMonitorResponse.ExitTrigger.CAPITAL);

        IronCondorMonitorResponse dte = mapper.toResponse(
                3, "ABC", "2026-08-21", 21, false, 96.0,
                result(DebitSpreadEvaluator.Decision.CLOSE_DTE));
        assertThat(dte.getSpreadDecisionPut()).isEqualTo("CLOSE (DTE_GATE)");
        assertThat(dte.getExitTrigger()).isEqualTo(IronCondorMonitorResponse.ExitTrigger.DTE_GATE);
    }
}
