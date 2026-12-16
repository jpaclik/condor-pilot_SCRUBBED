package com.jep.condors.gex.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class DebitBacktestMathTest {

    @Test
    void putDebit_intrinsic_and_pnl() {
        // long put 90, short put 85 (width 5), debit 2
        assertThat(DebitBacktestMath.intrinsicAtExpiry(false, 90, 85, 80)).isEqualTo(5.0); // deep ITM -> width
        assertThat(DebitBacktestMath.intrinsicAtExpiry(false, 90, 85, 87)).isEqualTo(3.0); // between strikes
        assertThat(DebitBacktestMath.intrinsicAtExpiry(false, 90, 85, 95)).isEqualTo(0.0); // OTM
        assertThat(DebitBacktestMath.pnl(false, 90, 85, 2.0, 80)).isEqualTo(3.0);
        assertThat(DebitBacktestMath.pnl(false, 90, 85, 2.0, 95)).isEqualTo(-2.0);
    }

    @Test
    void callDebit_intrinsic() {
        // long call 100, short call 105 (width 5)
        assertThat(DebitBacktestMath.intrinsicAtExpiry(true, 100, 105, 110)).isEqualTo(5.0);
        assertThat(DebitBacktestMath.intrinsicAtExpiry(true, 100, 105, 103)).isEqualTo(3.0);
        assertThat(DebitBacktestMath.intrinsicAtExpiry(true, 100, 105, 98)).isEqualTo(0.0);
    }

    @Test
    void returnOnRisk_dividesByDebit_zeroSafe() {
        assertThat(DebitBacktestMath.returnOnRisk(3.0, 2.0)).isEqualTo(1.5);
        assertThat(DebitBacktestMath.returnOnRisk(3.0, 0.0)).isEqualTo(0.0);
    }

    @Test
    void impliedPop_recoversScorerPop() {
        // score 0.175 at RR 1.5 -> POP (1.175/2.5) = 0.47
        assertThat(DebitBacktestMath.impliedPop(0.175, 1.5)).isCloseTo(0.47, within(1e-9));
    }

    @Test
    void spearman_monotoneAndReversed() {
        double[] x = {1, 2, 3, 4, 5};
        double[] up = {10, 20, 30, 40, 50};
        double[] down = {50, 40, 30, 20, 10};
        assertThat(DebitBacktestMath.spearman(x, up)).isCloseTo(1.0, within(1e-9));
        assertThat(DebitBacktestMath.spearman(x, down)).isCloseTo(-1.0, within(1e-9));
    }

    @Test
    void spearman_handlesTiesViaAverageRank() {
        double[] x = {1, 2, 2, 3};
        double[] y = {1, 2, 2, 3};
        assertThat(DebitBacktestMath.spearman(x, y)).isCloseTo(1.0, within(1e-9));
    }
}
