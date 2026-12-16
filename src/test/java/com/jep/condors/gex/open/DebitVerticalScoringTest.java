package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jep.condors.data.ScoredSpread;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;

class DebitVerticalScoringTest {

    private final SpreadTypeDecider decider = new SpreadTypeDecider();

    /**
     * A debit vertical fixture. Only the fields read by scoreDebitVertical are populated:
     * shortLeg/longLeg greeks delta + strike, shortDelta, and the (debit-framed) rewardRiskRatio.
     * Uses the proven Option/Greeks field-access pattern from HistoricalOptionChainAdapter.
     */
    private ScoredSpread debitCallSpread(double soldDelta, double boughtDelta, double debitPaid, double width) {
        Greeks soldG = new Greeks();
        soldG.setDelta((float) soldDelta);
        Option sold = new Option();
        sold.greeks = soldG;
        sold.setStrike((float) (100.0 + width)); // far/high leg

        Greeks boughtG = new Greeks();
        boughtG.setDelta((float) boughtDelta);
        Option bought = new Option();
        bought.greeks = boughtG;
        bought.setStrike(100f);                  // near/low leg

        ScoredSpread s = new ScoredSpread();
        s.setCall(true);
        s.setShortLeg(sold);
        s.setLongLeg(bought);
        s.setShortDelta((float) soldDelta);
        // debit-framed R/R: (width - debit)/debit
        s.setRewardRiskRatio((float) ((width - debitPaid) / debitPaid));
        return s;
    }

    private ScoredSpread debitPutSpread(double soldDelta, double boughtDelta, double debitPaid, double width) {
        Greeks soldG = new Greeks();
        soldG.setDelta((float) soldDelta);
        Option sold = new Option();
        sold.greeks = soldG;
        sold.setStrike((float) (100.0 - width)); // far/low leg (short)

        Greeks boughtG = new Greeks();
        boughtG.setDelta((float) boughtDelta);
        Option bought = new Option();
        bought.greeks = boughtG;
        bought.setStrike(100f);                  // near/high leg (long)

        ScoredSpread s = new ScoredSpread();
        s.setCall(false);
        s.setShortLeg(sold);
        s.setLongLeg(bought);
        s.setShortDelta((float) soldDelta);
        s.setRewardRiskRatio((float) ((width - debitPaid) / debitPaid));
        return s;
    }

    // ---- scoreDebitVertical: expected return on risk ---------------------------

    private static final double NEG_GAMMA = -5_000_000.0; // favorable: wall is a magnet
    private static final double POS_GAMMA =  5_000_000.0; // unfavorable: wall is support

    @Test
    void rewardsNearAtmBoughtLeg() {
        ScoredSpread good = debitCallSpread(0.20, 0.45, 2.0, 5.0);
        ScoredSpread weak = debitCallSpread(0.20, 0.30, 2.0, 5.0); // bought leg further OTM
        double goodScore = decider.scoreDebitVertical(good, 0.8, NEG_GAMMA, 5.0);
        double weakScore = decider.scoreDebitVertical(weak, 0.8, NEG_GAMMA, 5.0);
        assertThat(goodScore).isGreaterThan(weakScore);
        assertThat(goodScore).isGreaterThan(0.0);
    }

    @Test
    void higherRewardRisk_outranksStrongWallLowRR() {
        // The former inversion: a 3:1 debit with no wall must beat a 1:1 debit with a strong wall.
        ScoredSpread highRr        = debitCallSpread(0.20, 0.45, 1.0, 4.0); // RR 3.0
        ScoredSpread lowRrStrongWall = debitCallSpread(0.20, 0.45, 1.0, 2.0); // RR 1.0
        double a = decider.scoreDebitVertical(highRr, 0.0, NEG_GAMMA, 4.0);
        double b = decider.scoreDebitVertical(lowRrStrongWall, 0.9, NEG_GAMMA, 2.0);
        assertThat(a).isGreaterThan(b);
    }

    @Test
    void cheaperDebit_scoresHigher() {
        ScoredSpread cheap     = debitCallSpread(0.20, 0.45, 1.0, 5.0); // higher RR + breakeven nearer long strike
        ScoredSpread expensive = debitCallSpread(0.20, 0.45, 3.0, 5.0);
        assertThat(decider.scoreDebitVertical(cheap, 0.5, NEG_GAMMA, 5.0))
                .isGreaterThan(decider.scoreDebitVertical(expensive, 0.5, NEG_GAMMA, 5.0));
    }

    @Test
    void strongWall_helpsUnderNegativeGamma_hurtsUnderPositive() {
        ScoredSpread s = debitCallSpread(0.20, 0.45, 2.0, 5.0);
        double strongNeg = decider.scoreDebitVertical(s, 0.9, NEG_GAMMA, 5.0);
        double weakNeg   = decider.scoreDebitVertical(s, 0.1, NEG_GAMMA, 5.0);
        double strongPos = decider.scoreDebitVertical(s, 0.9, POS_GAMMA, 5.0);
        double weakPos   = decider.scoreDebitVertical(s, 0.1, POS_GAMMA, 5.0);
        assertThat(strongNeg).isGreaterThan(weakNeg);  // magnet regime: stronger wall helps
        assertThat(strongPos).isLessThan(weakPos);     // support regime: stronger wall hurts
    }

    @Test
    void negativeExpectedReturn_scoresNegative() {
        ScoredSpread poor = debitCallSpread(0.20, 0.45, 1.5, 2.0); // RR ~0.33, weak POP
        assertThat(decider.scoreDebitVertical(poor, 0.5, POS_GAMMA, 2.0)).isLessThan(0.0);
    }

    @Test
    void disqualified_whenNoProfitPossible() {
        ScoredSpread bad = debitCallSpread(0.20, 0.45, 5.0, 5.0); // debit == width -> RR 0
        assertThat(decider.scoreDebitVertical(bad, 0.8, NEG_GAMMA, 5.0)).isEqualTo(-1.0);
    }

    @Test
    void putDebit_usesPutBreakevenBranch() {
        // long put K=100 (|Δ|0.45), short put K=95 (|Δ|0.20), debit 2, width 5 -> RR 1.5.
        // Put breakeven = 100 - 2 = 98 -> POP0 0.35; favorable regime + wall 0.8 -> POP 0.47
        // -> score ~0.175. The wrong (call-style) breakeven would give ~0.675, so this pins the branch.
        ScoredSpread put = debitPutSpread(0.20, 0.45, 2.0, 5.0);
        double score = decider.scoreDebitVertical(put, 0.8, NEG_GAMMA, 5.0);
        assertThat(score).isCloseTo(0.175, within(0.02));
    }

    // ---- decide(PositionMode.DEBIT, ...) overload -----------------------------

    @Test
    void decideDebit_choosesHigherScoringSide() {
        ScoredSpread call = debitCallSpread(0.20, 0.45, 2.0, 5.0);
        var result = decider.decide(
                PositionMode.DEBIT,
                StrategyMode.VERTICAL_ONLY,
                null,            // tech unused on the gex-driven debit path
                0.2,             // putGexBias (weak)
                0.9,             // callGexBias (strong -> favors the call debit)
                NEG_GAMMA,       // signedTotalGex
                5.0,             // width
                List.of(),       // no put debit candidates
                List.of(call)    // one call debit candidate
        );
        assertThat(result.decision).isEqualTo(SpreadTypeDecider.SpreadDecision.CALL_VERTICAL);
        assertThat(result.score).isGreaterThan(0.0);
    }

    @Test
    void decideDebit_noneWhenNoViableCandidates() {
        var result = decider.decide(
                PositionMode.DEBIT,
                StrategyMode.VERTICAL_ONLY,
                null, 0.5, 0.5, NEG_GAMMA, 5.0,
                List.of(), List.of()
        );
        assertThat(result.decision).isEqualTo(SpreadTypeDecider.SpreadDecision.NONE);
    }
}
