package com.jep.condors.gex.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import com.jep.tw.shared.data.tradier.Option;

class MaxPainCalculatorTest {

    private Option opt(boolean isCall, double strike, int oi) {
        Option o = new Option();
        o.strike = (float) strike;
        o.optionType = isCall ? "call" : "put";
        o.openInterest = oi;
        return o;
    }

    /* ===== adversePullPct: signed so POSITIVE = pin on the side that threatens the spread ===== */

    @Test
    void putSpread_pinBelowSpot_isAdverse_positive() {
        // spot 100, max pain 95 -> downside pull toward the short put -> +5%
        assertThat(MaxPainCalculator.adversePullPct(100.0, 95.0, false))
                .isCloseTo(5.0, Offset.offset(0.001));
    }

    @Test
    void putSpread_pinAboveSpot_isFavorable_negative() {
        assertThat(MaxPainCalculator.adversePullPct(100.0, 108.0, false))
                .isCloseTo(-8.0, Offset.offset(0.001));
    }

    @Test
    void callSpread_pinAboveSpot_isAdverse_positive() {
        // spot 100, max pain 110 -> upside pull toward the short call -> +10%
        assertThat(MaxPainCalculator.adversePullPct(100.0, 110.0, true))
                .isCloseTo(10.0, Offset.offset(0.001));
    }

    @Test
    void nullMaxPain_orNonPositiveSpot_returnsNull() {
        assertThat(MaxPainCalculator.adversePullPct(100.0, null, false)).isNull();
        assertThat(MaxPainCalculator.adversePullPct(0.0, 95.0, false)).isNull();
        assertThat(MaxPainCalculator.adversePullPct(null, 95.0, true)).isNull();
    }

    /* ===== strike: OI-weighted pin = strike minimizing total holder payoff ===== */

    @Test
    void strike_findsOiWeightedPin() {
        // Symmetric OI around 100 -> pin at the middle strike 100.
        List<Option> chain = List.of(
                opt(true, 95, 10), opt(true, 100, 10), opt(true, 105, 10),
                opt(false, 95, 10), opt(false, 100, 10), opt(false, 105, 10));
        assertThat(MaxPainCalculator.strike(chain)).isEqualTo(100.0);
    }

    @Test
    void strike_nullOrEmptyChain_returnsNull() {
        assertThat(MaxPainCalculator.strike(null)).isNull();
        assertThat(MaxPainCalculator.strike(List.of())).isNull();
    }
}
