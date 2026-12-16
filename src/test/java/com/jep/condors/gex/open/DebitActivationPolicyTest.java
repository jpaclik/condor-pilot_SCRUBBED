package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.data.GexBias;

class DebitActivationPolicyTest {

    private final DebitActivationPolicy policy = new DebitActivationPolicy();

    // BULLISH regime: bullish credit = PUT spread. If put credit is blocked, redirect to a CALL debit.
    @Test
    void bullish_putCreditBlocked_emitsCallDebit() {
        DebitActivationPolicy.DebitActivation a =
                policy.decide(true, true, GexBias.BULLISH, false /*putCreditAllowed*/, true);
        assertThat(a.emit()).isTrue();
        assertThat(a.isCall()).isTrue();
        assertThat(a.positionType()).isEqualTo("CALL_DEBIT_VERTICAL");
    }

    // BEARISH regime: bearish credit = CALL spread. If call credit is blocked, redirect to a PUT debit.
    @Test
    void bearish_callCreditBlocked_emitsPutDebit() {
        DebitActivationPolicy.DebitActivation a =
                policy.decide(true, true, GexBias.BEARISH, true, false /*callCreditAllowed*/);
        assertThat(a.emit()).isTrue();
        assertThat(a.isCall()).isFalse();
        assertThat(a.positionType()).isEqualTo("PUT_DEBIT_VERTICAL");
    }

    @Test
    void noEmit_whenCreditStillAllowed() {
        // bullish but put credit still allowed -> credit handles it, no debit
        assertThat(policy.decide(true, true, GexBias.BULLISH, true, true).emit()).isFalse();
        // bearish but call credit still allowed
        assertThat(policy.decide(true, true, GexBias.BEARISH, true, true).emit()).isFalse();
    }

    @Test
    void noEmit_whenDisabled() {
        assertThat(policy.decide(false, true, GexBias.BULLISH, false, false).emit()).isFalse();
    }

    @Test
    void noEmit_whenNotPaperAccount() {
        // safety invariant: debit never activates on a live account
        assertThat(policy.decide(true, false, GexBias.BULLISH, false, false).emit()).isFalse();
    }

    @Test
    void noEmit_whenRegimeNeutral() {
        assertThat(policy.decide(true, true, GexBias.NEUTRAL, false, false).emit()).isFalse();
    }
}
