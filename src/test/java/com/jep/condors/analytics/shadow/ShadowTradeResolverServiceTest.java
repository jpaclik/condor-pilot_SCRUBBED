package com.jep.condors.analytics.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

/**
 * The resolver used to finalize a shadow trade the moment its drawdown breached the stop, so
 * final_pnl_pct for those was the *stopped* value — the same blind spot as the live book. To turn
 * the shadow process into a clean stop-vs-hold backtest we (a) run every shadow to expiry
 * regardless of the stop, and (b) capture the P&L at the first stop breach in a separate field, so
 * each row carries BOTH arms: stop_point_pnl_pct (what stopping would lock in) and final_pnl_pct
 * (held to expiry).
 */
class ShadowTradeResolverServiceTest {

    private ShadowTradePathStats stats(double maxDrawdownPct, double finalPnlPct, int dte) {
        return new ShadowTradePathStats(0.0, maxDrawdownPct, finalPnlPct, dte, false);
    }

    @Test
    void runsToExpiry_doesNotResolveWhenStopBreachedButDteRemains() {
        ShadowTradeEntity t = new ShadowTradeEntity();
        t.setWouldHaveHitStopLoss(true);                       // stop already breached
        // 5 DTE left -> must keep tracking to expiry, NOT resolve early on the stop.
        assertThat(ShadowTradeResolverService.shouldResolve(t, stats(-250, -250, 5))).isFalse();
    }

    @Test
    void resolvesAtFinalEvalDte() {
        ShadowTradeEntity t = new ShadowTradeEntity();
        assertThat(ShadowTradeResolverService.shouldResolve(t, stats(-10, -10, 1))).isTrue();
    }

    @Test
    void capturesStopPointPnlOnceAtFirstBreach_thenLeavesItForHeldOutcome() {
        ShadowTradeEntity t = new ShadowTradeEntity();
        // Day the stop first fires: drawdown crosses -200%, P&L ~ -205%.
        ShadowTradeResolverService.applyDerivedMetrics(t, stats(-205, -205, 8));
        assertThat(t.getWouldHaveHitStopLoss()).isTrue();
        assertThat(t.getStopPointPnlPct()).isEqualTo(-205.0, within(0.001));
        // A later cycle recovers toward expiry; the stop-point P&L must NOT be overwritten,
        // so final_pnl_pct can later record the true held-to-expiry value independently.
        ShadowTradeResolverService.applyDerivedMetrics(t, stats(-205, 30.0, 2));
        assertThat(t.getStopPointPnlPct()).isEqualTo(-205.0, within(0.001));
    }

    @Test
    void noStopPointWhenDrawdownNeverBreachesStop() {
        ShadowTradeEntity t = new ShadowTradeEntity();
        ShadowTradeResolverService.applyDerivedMetrics(t, stats(-50, -20, 10));
        assertThat(t.getWouldHaveHitStopLoss()).isFalse();
        assertThat(t.getStopPointPnlPct()).isNull();
    }
}
