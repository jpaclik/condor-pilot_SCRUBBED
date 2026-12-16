package com.jep.condors.gex.defence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.defence.DebitSpreadEvaluator.Decision;

class DebitSpreadMonitorTest {

    private DebitSpreadMonitor monitor() {
        return new DebitSpreadMonitor(new DebitSpreadEvaluator());
    }

    private static final long STALL_THRESHOLD_MIN = 480;
    private static final double MIN_PROGRESS_DELTA = 0.05;

    @Test
    void firstSample_holdsWithComputedPnl() {
        DebitSpreadMonitor m = monitor();
        Instant t0 = Instant.parse("2026-06-14T14:00:00Z");
        DebitSpreadMonitor.DebitMonitorResult r = m.evaluate(
                1L, true, 2.0, 2.2, 1, 100.0, 101.0, 105.0, 40, t0, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);
        assertThat(r.decision()).isEqualTo(Decision.HOLD);
        assertThat(r.profitDollars()).isCloseTo(20.0, within(0.001)); // 100*(2.2-2.0)
        assertThat(r.profitPct()).isCloseTo(10.0, within(0.001));
        assertThat(r.directionalProgress()).isCloseTo(0.2, within(0.001)); // (101-100)/(105-100)
        assertThat(r.stalledMinutes()).isEqualTo(0);
    }

    @Test
    void noProgress_accumulatesStall_thenClosesStalled() {
        DebitSpreadMonitor m = monitor();
        Instant t0 = Instant.parse("2026-06-14T14:00:00Z");
        m.evaluate(2L, true, 2.0, 2.1, 1, 100.0, 101.0, 105.0, 40, t0, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);

        // 500 minutes later, no directional improvement -> stall exceeds threshold
        Instant t1 = t0.plus(Duration.ofMinutes(500));
        DebitSpreadMonitor.DebitMonitorResult r = m.evaluate(
                2L, true, 2.0, 2.1, 1, 100.0, 101.0, 105.0, 40, t1, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);
        assertThat(r.stalledMinutes()).isEqualTo(500);
        assertThat(r.decision()).isEqualTo(Decision.CLOSE_STALLED);
    }

    @Test
    void directionalImprovement_resetsStallTimer() {
        DebitSpreadMonitor m = monitor();
        Instant t0 = Instant.parse("2026-06-14T14:00:00Z");
        m.evaluate(3L, true, 2.0, 2.1, 1, 100.0, 101.0, 105.0, 40, t0, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);

        // 300 min later the underlying advanced (progress 0.2 -> 0.6) -> timer resets
        Instant t1 = t0.plus(Duration.ofMinutes(300));
        DebitSpreadMonitor.DebitMonitorResult r = m.evaluate(
                3L, true, 2.0, 2.4, 1, 100.0, 103.0, 105.0, 40, t1, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);
        assertThat(r.directionalProgress()).isCloseTo(0.6, within(0.001));
        assertThat(r.stalledMinutes()).isEqualTo(0);
        assertThat(r.decision()).isEqualTo(Decision.HOLD);
    }

    @Test
    void profitTarget_takesPrecedence() {
        DebitSpreadMonitor m = monitor();
        Instant t0 = Instant.parse("2026-06-14T14:00:00Z");
        DebitSpreadMonitor.DebitMonitorResult r = m.evaluate(
                4L, true, 2.0, 4.0, 1, 100.0, 104.0, 105.0, 40, t0, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);
        assertThat(r.decision()).isEqualTo(Decision.PROFIT_TARGET);
    }

    @Test
    void dteGate_closesNearExpiryNotAtTarget() {
        DebitSpreadMonitor m = monitor();
        Instant t0 = Instant.parse("2026-06-14T14:00:00Z");
        DebitSpreadMonitor.DebitMonitorResult r = m.evaluate(
                5L, true, 2.0, 2.2, 1, 100.0, 102.0, 105.0, 20, t0, STALL_THRESHOLD_MIN, MIN_PROGRESS_DELTA);
        assertThat(r.decision()).isEqualTo(Decision.CLOSE_DTE);
    }
}
