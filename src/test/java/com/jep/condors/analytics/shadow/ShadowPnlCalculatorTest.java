package com.jep.condors.analytics.shadow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class ShadowPnlCalculatorTest {

    // CREDIT: profit when the spread value FALLS below the entry credit.
    @Test
    void credit_profitsWhenValueFalls() {
        assertThat(ShadowPnlCalculator.pnlPct(false, 1.0, 0.5)).isCloseTo(50.0, within(0.0001));
        assertThat(ShadowPnlCalculator.pnlPct(false, 1.0, 1.5)).isCloseTo(-50.0, within(0.0001));
    }

    // DEBIT: profit when the spread value RISES above the entry debit (inverted).
    @Test
    void debit_profitsWhenValueRises() {
        assertThat(ShadowPnlCalculator.pnlPct(true, 2.0, 3.0)).isCloseTo(50.0, within(0.0001));
        assertThat(ShadowPnlCalculator.pnlPct(true, 2.0, 1.0)).isCloseTo(-50.0, within(0.0001));
    }

    // Credit and debit are sign-mirror images for the same value move.
    @Test
    void creditAndDebit_areMirrorImages() {
        double valueMove = ShadowPnlCalculator.pnlPct(false, 2.0, 2.5);  // credit: value rose -> loss
        double debitMove = ShadowPnlCalculator.pnlPct(true, 2.0, 2.5);   // debit: value rose -> gain
        assertThat(valueMove).isCloseTo(-debitMove, within(0.0001));
    }

    @Test
    void zeroOrNegativeEntry_returnsZero() {
        assertThat(ShadowPnlCalculator.pnlPct(false, 0.0, 1.0)).isEqualTo(0.0);
        assertThat(ShadowPnlCalculator.pnlPct(true, 0.0, 1.0)).isEqualTo(0.0);
        assertThat(ShadowPnlCalculator.pnlPct(true, -1.0, 1.0)).isEqualTo(0.0);
    }
}
