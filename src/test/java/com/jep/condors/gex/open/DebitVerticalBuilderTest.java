package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;

class DebitVerticalBuilderTest {

    private final DebitVerticalBuilder builder = new DebitVerticalBuilder();

    private Option opt(boolean isCall, double strike, double delta, double bid, double ask) {
        Greeks g = new Greeks();
        g.setDelta((float) delta);
        Option o = new Option();
        o.greeks = g;
        o.strike = (float) strike;
        o.optionType = isCall ? "call" : "put";
        o.bid = (float) bid;
        o.ask = (float) ask;
        return o;
    }

    /** Call chain around spot=100: ATM ~0.45, OTM ~0.20, far ~0.08, plus puts as noise. */
    private List<Option> callChain() {
        return List.of(
                opt(true, 100, 0.45, 4.8, 5.2),   // bought (near ATM)
                opt(true, 105, 0.20, 2.3, 2.7),   // sold (further OTM)
                opt(true, 110, 0.08, 0.9, 1.1),   // far OTM (should not be chosen as sold)
                opt(false, 95, -0.30, 2.0, 2.4),  // put noise
                opt(false, 90, -0.15, 1.0, 1.2)
        );
    }

    @Test
    void buildsCallDebit_boughtNearAtm_soldFurtherOtm() {
        ScoredSpread s = builder.build(callChain(), true, 100.0);
        assertThat(s).isNotNull();
        assertThat(s.isCall()).isTrue();
        assertThat(s.getLongLeg().getStrike()).isEqualTo(100f);   // bought near ATM
        assertThat(s.getShortLeg().getStrike()).isEqualTo(105f);  // sold further OTM
        assertThat(Math.abs(s.getShortDelta())).isCloseTo(0.20f, within(0.001f));
    }

    @Test
    void callDebit_hasDebitFramedRewardRisk() {
        // debit = mid(bought 5.0) - mid(sold 2.5) = 2.5; width = 5; R/R = (5-2.5)/2.5 = 1.0
        ScoredSpread s = builder.build(callChain(), true, 100.0);
        assertThat(s.getRewardRiskRatio()).isCloseTo(1.0f, within(0.01f));
    }

    @Test
    void buildsPutDebit_soldStrikeBelowBought() {
        List<Option> putChain = List.of(
                opt(false, 100, -0.45, 4.8, 5.2),  // bought near ATM
                opt(false, 95, -0.20, 2.3, 2.7),   // sold further OTM (lower strike)
                opt(false, 90, -0.08, 0.9, 1.1),
                opt(true, 105, 0.30, 2.0, 2.4)     // call noise
        );
        ScoredSpread s = builder.build(putChain, false, 100.0);
        assertThat(s).isNotNull();
        assertThat(s.isCall()).isFalse();
        assertThat(s.getLongLeg().getStrike()).isEqualTo(100f);
        assertThat(s.getShortLeg().getStrike()).isEqualTo(95f);
        assertThat(s.getShortLeg().getStrike()).isLessThan(s.getLongLeg().getStrike());
    }

    @Test
    void returnsNull_onEmptyChain() {
        assertThat(builder.build(List.of(), true, 100.0)).isNull();
    }

    @Test
    void returnsNull_whenNoOtmSoldLegBeyondBought() {
        // only one call strike — no further-OTM leg to sell
        List<Option> thin = List.of(opt(true, 100, 0.45, 4.8, 5.2));
        assertThat(builder.build(thin, true, 100.0)).isNull();
    }
}
