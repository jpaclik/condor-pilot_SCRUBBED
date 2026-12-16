package com.jep.condors.gex.defence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.defence.DebitSpreadEvaluator.Decision;

class DebitSpreadEvaluatorTest {

    private final DebitSpreadEvaluator eval = new DebitSpreadEvaluator();

    // ---- P&L (inverted from credit: profit when mark rises above debit paid) ----

    @Test
    void profitDollars_risesWithMark() {
        // entry debit 2.0, mark 3.0, 2 contracts -> 100*(3-2)*2 = 200
        assertThat(eval.profitDollars(2.0, 3.0, 2)).isEqualTo(200.0);
    }

    @Test
    void profitDollars_negativeWhenMarkBelowDebit() {
        assertThat(eval.profitDollars(2.0, 1.5, 1)).isEqualTo(-50.0);
    }

    @Test
    void profitPct_relativeToDebitPaid() {
        assertThat(eval.profitPct(2.0, 3.0)).isCloseTo(50.0, within(0.001));  // +50%
        assertThat(eval.profitPct(2.0, 4.0)).isCloseTo(100.0, within(0.001)); // +100% = 2x
        assertThat(eval.profitPct(0.0, 4.0)).isEqualTo(0.0);                  // bad data guard
    }

    // ---- directional progress / strike-passed ----

    @Test
    void passedSoldStrike_call() {
        assertThat(eval.passedSoldStrike(106, 105, true)).isTrue();
        assertThat(eval.passedSoldStrike(104, 105, true)).isFalse();
    }

    @Test
    void passedSoldStrike_put() {
        assertThat(eval.passedSoldStrike(94, 95, false)).isTrue();
        assertThat(eval.passedSoldStrike(96, 95, false)).isFalse();
    }

    @Test
    void directionalProgress_halfway() {
        assertThat(eval.directionalProgress(100, 102.5, 105, true)).isCloseTo(0.5, within(0.001));
        assertThat(eval.directionalProgress(100, 97.5, 95, false)).isCloseTo(0.5, within(0.001));
    }

    // ---- exit decision ----

    @Test
    void decide_profitTarget_atTwiceDebit() {
        // mark 4.0 >= 2x debit 2.0 -> PROFIT_TARGET
        assertThat(eval.decide(4.0, 2.0, 102, 105, true, 40, 0, 480)).isEqualTo(Decision.PROFIT_TARGET);
    }

    @Test
    void decide_profitTarget_whenUnderlyingPassedSoldStrike() {
        // mark only 2.5 (<2x) but underlying passed the sold call strike -> take profit
        assertThat(eval.decide(2.5, 2.0, 106, 105, true, 40, 0, 480)).isEqualTo(Decision.PROFIT_TARGET);
    }

    @Test
    void decide_closeStalled_whenStallTimerExceeded() {
        assertThat(eval.decide(2.1, 2.0, 101, 105, true, 40, 500, 480)).isEqualTo(Decision.CLOSE_STALLED);
    }

    @Test
    void decide_closeDte_whenNearExpiryAndNotAtTarget() {
        // dte 20 <= gate, not passed, not full target, not stalled -> CLOSE_DTE (stop theta bleed)
        assertThat(eval.decide(2.2, 2.0, 102, 105, true, 20, 0, 480)).isEqualTo(Decision.CLOSE_DTE);
    }

    @Test
    void decide_hold_whenProgressingWithRunway() {
        assertThat(eval.decide(2.6, 2.0, 103, 105, true, 40, 100, 480)).isEqualTo(Decision.HOLD);
    }

    @Test
    void decide_hold_onBadDebitData() {
        assertThat(eval.decide(2.6, 0.0, 103, 105, true, 10, 999, 480)).isEqualTo(Decision.HOLD);
    }
}
