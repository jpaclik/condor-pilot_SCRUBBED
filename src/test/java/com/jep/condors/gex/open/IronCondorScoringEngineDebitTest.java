package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class IronCondorScoringEngineDebitTest {

    private final IronCondorScoringEngine engine = new IronCondorScoringEngine();

    @Test
    void debitRr_normalizesAcrossBand() {
        // width=5.0, debit=2.0 -> (5-2)/2 = 1.5 R/R -> at MAX_DEBIT_RR -> 1.0
        assertThat(engine.scoreDebitRewardRisk(2.0, 5.0)).isEqualTo(1.0);
    }

    @Test
    void debitRr_midBandScoresPartial() {
        // width=5.0, debit=3.5 -> (5-3.5)/3.5 = 0.4286 R/R
        // MIN_DEBIT_RR=0.30, MAX_DEBIT_RR=1.50 -> (0.4286-0.30)/(1.50-0.30) = 0.107
        assertThat(engine.scoreDebitRewardRisk(3.5, 5.0)).isCloseTo(0.107, within(0.01));
    }

    @Test
    void debitRr_rejectsZeroOrNegativeDebit() {
        assertThat(engine.scoreDebitRewardRisk(0.0, 5.0)).isEqualTo(0.0);
        assertThat(engine.scoreDebitRewardRisk(-1.0, 5.0)).isEqualTo(0.0);
    }

    @Test
    void debitRr_rejectsDebitAtOrAboveWidth() {
        // debit >= width means no profit possible
        assertThat(engine.scoreDebitRewardRisk(5.0, 5.0)).isEqualTo(0.0);
        assertThat(engine.scoreDebitRewardRisk(6.0, 5.0)).isEqualTo(0.0);
    }

    @Test
    void debitRr_rejectsNonFinite() {
        assertThat(engine.scoreDebitRewardRisk(Double.NaN, 5.0)).isEqualTo(0.0);
        assertThat(engine.scoreDebitRewardRisk(2.0, Double.NaN)).isEqualTo(0.0);
    }
}
