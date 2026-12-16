package com.jep.condors.analytics.outcome.postprocess;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.gex.open.PositionMode;

class PositionOutcomePostProcessorDebitTest {

    @Test
    void debitMaxRisk_isNetDebitPaid_oneContract() {
        // initial_credit is the negative TOTAL opening debit: -1.38 → $138 at risk.
        assertThat(PositionOutcomePostProcessorImpl.computeDebitMaxRisk(-1.38))
                .isCloseTo(138.0, Offset.offset(0.001));
    }

    @Test
    void debitMaxRisk_isNetDebitPaid_multiContractTotal() {
        // 3 contracts @ $1.38 → initial_credit -4.14 → $414 at risk.
        assertThat(PositionOutcomePostProcessorImpl.computeDebitMaxRisk(-4.14))
                .isCloseTo(414.0, Offset.offset(0.001));
    }

    @Test
    void backfillRiskMetrics_debit_usesDebitPaidDenominator() {
        PositionOutcomeEntity o = new PositionOutcomeEntity();
        o.setPositionMode(PositionMode.DEBIT);
        o.setSpreadWidth(49.0);     // width is large but irrelevant for a debit's max risk
        o.setContracts(1);
        o.setInitialCredit(-1.38);  // paid $138
        o.setRealizedPlDollars(62.0);

        PositionOutcomePostProcessorImpl.backfillRiskMetrics(o);

        assertThat(o.getMaxRisk()).isCloseTo(138.0, Offset.offset(0.001));
        assertThat(o.getRealizedPlPercent()).isCloseTo(62.0 / 138.0, Offset.offset(0.0001));
    }

    @Test
    void backfillRiskMetrics_credit_unchanged() {
        PositionOutcomeEntity o = new PositionOutcomeEntity();
        o.setPositionMode(PositionMode.CREDIT);
        o.setSpreadWidth(5.0);
        o.setContracts(1);
        o.setInitialCredit(1.00);   // collected $100; max risk = 5*100 - 100 = 400
        o.setRealizedPlDollars(50.0);

        PositionOutcomePostProcessorImpl.backfillRiskMetrics(o);

        assertThat(o.getMaxRisk()).isCloseTo(400.0, Offset.offset(0.001));
    }
}
