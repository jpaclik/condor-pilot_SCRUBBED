package com.jep.condors.gex.search.stage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.open.UiSpreadCandidateRow;

class AssembleUiRowsTest {

    private UiSpreadCandidateRow row(String symbol, String positionType, double blended) {
        UiSpreadCandidateRow r = new UiSpreadCandidateRow();
        r.setSymbol(symbol);
        r.setPositionType(positionType);
        r.setBlendedScore(blended);
        return r;
    }

    @Test
    void filter_keepsCreditAtOrAboveThreshold_dropsBelow() {
        var rows = List.of(row("A", "Put spread", 0.55), row("B", "Put spread", 0.50));
        var out = AssembleUiRows.filterByScore(rows, 52);
        assertThat(out).extracting(UiSpreadCandidateRow::getSymbol).containsExactly("A");
    }

    @Test
    void filter_keepsDebitBelowCreditThreshold_includingNegative_dropsDisqualified() {
        var rows = List.of(
                row("A", "Put debit", 0.175),   // below the 0.52 credit gate but a valid debit
                row("B", "Call debit", -0.30),  // negative EV, still shown
                row("C", "Put debit", -1.0));   // disqualified sentinel
        var out = AssembleUiRows.filterByScore(rows, 52);
        assertThat(out).extracting(UiSpreadCandidateRow::getSymbol).containsExactlyInAnyOrder("A", "B");
    }

    @Test
    void cap_countsCreditAndDebitSeparately() {
        var rows = List.of(
                row("X", "Put spread", 0.60),
                row("X", "Call spread", 0.58),
                row("X", "Put debit", 0.20));
        var out = AssembleUiRows.capPerSymbol(rows, 2);
        assertThat(out).hasSize(3); // 2 credit (cap) + 1 debit (own cap)
    }

    @Test
    void cap_limitsSameTypePerSymbol() {
        var rows = List.of(
                row("X", "Put spread", 0.60),
                row("X", "Call spread", 0.58),
                row("X", "Put spread", 0.56));
        var out = AssembleUiRows.capPerSymbol(rows, 2);
        assertThat(out).hasSize(2);
    }
}
