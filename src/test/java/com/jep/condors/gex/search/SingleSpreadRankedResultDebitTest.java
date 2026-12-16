package com.jep.condors.gex.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;

class SingleSpreadRankedResultDebitTest {

    @Test
    void legacyConstructorDefaultsToCredit() {
        SingleSpreadRankedResult r = new SingleSpreadRankedResult(
                "ABC", "PUT_VERTICAL", null, "rationale",
                0.5, 0.5, 0.5, 1L, SpreadDecision.PUT_VERTICAL, 40, 0.2, null, 0.0);
        assertThat(r.debit()).isFalse();
    }

    @Test
    void debitFlagPreservedAcrossWithAdjustedScore() {
        SingleSpreadRankedResult r = new SingleSpreadRankedResult(
                "ABC", "CALL_VERTICAL", null, "DEBIT ...",
                0.6, 0.0, 0.6, 2L, SpreadDecision.CALL_VERTICAL, 40, 0.2, null, 0.0,
                true);
        assertThat(r.debit()).isTrue();
        assertThat(r.withAdjustedScore(0.9).debit()).isTrue();
    }
}
