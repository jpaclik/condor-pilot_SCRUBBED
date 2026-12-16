package com.jep.condors.gex.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.jep.condors.data.ScoredSpread;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.SpreadTypeDecider.SpreadDecision;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.tw.shared.data.tradier.Greeks;
import com.jep.tw.shared.data.tradier.Option;

class UiRowAssemblerDebitTest {

    private final UiRowAssembler assembler = new UiRowAssembler();

    /** Call debit: bought (long) near-ATM @105, sold (short) far @110; spreadFee negative. */
    private ScoredSpread debitCallSpread() {
        Option sold = new Option();   // short leg = sold/far
        Greeks sg = new Greeks(); sg.setDelta(0.20f); sg.setTheta(-0.01f); sold.setGreeks(sg);
        sold.setStrike(110f); sold.setOptionType("CALL");

        Option bought = new Option(); // long leg = bought/near
        Greeks bg = new Greeks(); bg.setDelta(0.45f); bg.setTheta(-0.02f); bought.setGreeks(bg);
        bought.setStrike(105f); bought.setOptionType("CALL");

        ScoredSpread s = new ScoredSpread();
        s.setCall(true);
        s.setShortLeg(sold);
        s.setLongLeg(bought);
        s.setShortStrike(110f);      // getShortStrike() reads this field directly
        s.setShortDelta(0.20f);
        s.setSpreadFee(-2.00f);      // net debit (negative by ScoredSpread convention)
        return s;
    }

    /** Minimal real GexContext with a call wall @110 so the row is "anchored". */
    private GexContext callWallGex() {
        return new GexContext(
                0.0,    // signedTotalGex
                0.0,    // absTotalGex
                0.0,    // putWallConfidence
                0.5,    // callWallConfidence
                null,   // dominantPutStrike
                110.0,  // dominantCallStrike
                null,   // putWallDistanceRatioSigned
                null,   // callWallDistanceRatioSigned
                null,   // fallbackPutWall
                0.0,    // fallbackPutConf
                null,   // fallbackCallWall
                0.0,    // fallbackCallConf
                1,      // clusterCount
                false,  // regimeSticky
                null,   // putCallIvSkew
                null    // putCallOiRatio
        );
    }

    @Test
    void debitResultBecomesCallDebitRowWithPositiveDebit() {
        SingleSpreadRankedResult r = new SingleSpreadRankedResult(
                "ABC", "CALL_VERTICAL", debitCallSpread(), "DEBIT CALL ...",
                0.6, 0.0, 0.6, 7L, SpreadDecision.CALL_VERTICAL, 40, 0.2, callWallGex(), 0.0, true);

        List<UiSpreadCandidateRow> rows = assembler.buildUiRows(
                List.of(r), Map.of("ABC", 106.0), Set.of());

        assertThat(rows).hasSize(1);
        UiSpreadCandidateRow row = rows.get(0);
        assertThat(row.getPositionType()).isEqualTo("Call debit");
        assertThat(row.getCallStrikes()).isEqualTo("110/105"); // sold(short)/bought(long)
        assertThat(row.getCallCredit()).isEqualTo("$2.00");     // debit shown positive
    }
}
