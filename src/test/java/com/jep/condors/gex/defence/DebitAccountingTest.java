package com.jep.condors.gex.defence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class DebitAccountingTest {

    // A debit opening is recorded as a NEGATIVE net spread price (premium paid),
    // the inverse of a credit opening (positive premium received).

    @Test
    void isDebitOpening_trueOnlyForNegative() {
        assertThat(DebitAccounting.isDebitOpening(-1.5)).isTrue();
        assertThat(DebitAccounting.isDebitOpening(1.5)).isFalse();   // credit opening
        assertThat(DebitAccounting.isDebitOpening(0.0)).isFalse();
    }

    @Test
    void entryDebitCost_isPositiveMagnitude() {
        assertThat(DebitAccounting.entryDebitCost(-2.5)).isCloseTo(2.5, within(0.0001));
    }

    @Test
    void entryDebitCost_zeroWhenNotADebit() {
        // a credit opening is not a debit — guard against misuse
        assertThat(DebitAccounting.entryDebitCost(2.5)).isEqualTo(0.0);
        assertThat(DebitAccounting.entryDebitCost(0.0)).isEqualTo(0.0);
    }

    @Test
    void profitDollars_profitsWhenMarkExceedsDebitPaid() {
        // opening -2.0 (debit 2.0), mark 3.0 -> 100*(3-2) = +100
        assertThat(DebitAccounting.profitDollars(-2.0, 3.0)).isCloseTo(100.0, within(0.0001));
    }

    @Test
    void profitDollars_lossWhenMarkBelowDebitPaid() {
        assertThat(DebitAccounting.profitDollars(-2.0, 1.5)).isCloseTo(-50.0, within(0.0001));
    }
}
