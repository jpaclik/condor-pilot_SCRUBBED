package com.jep.condors.analytics.outcome.postprocess;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;

/**
 * Regression tests for the multi-contract max-risk bug: the post-processor used to hard-code
 * contracts=1, so for a 3-contract position max_risk (and therefore realized_pl_percent) was
 * ~3x too small. initial_credit is the TOTAL spread credit across contracts (see
 * OrderTxTableRow.price javadoc), so contracts must be the real quantity for max_risk to be
 * (width*100*contracts - credit*100) consistently.
 *
 * The contract count = the number of spreads = the per-leg quantity. Because a single order can
 * fill in multiple clips (the same leg appears more than once, e.g. qty 2 then qty 1 = 3), the
 * resolver must SUM each distinct leg's quantity and take the max across legs — not read one
 * item per row.
 */
class PositionOutcomePostProcessorContractsTest {

    /** One opening leg fill. occ identifies the leg (distinct strikes -> distinct legs). */
    private TastyTransactionItem leg(String occ, String action, int qty) {
        TastyTransactionItem t = new TastyTransactionItem();
        t.setSymbol(occ);
        t.setAction(action);
        t.setQuantity(BigDecimal.valueOf(qty));
        return t;
    }

    private OrderTxTableRow openRow(TastyTransactionItem... items) {
        List<TastyTransactionItem> list = new ArrayList<>();
        for (TastyTransactionItem t : items) list.add(t);
        return OrderTxTableRow.builder().comment("open").tastyTxItems(list).build();
    }

    // A plain N-contract put vertical (one clip).
    private OrderTxTableRow vertical(int qty) {
        return openRow(leg("CVX260717P00165000", "Buy to Open", qty),
                       leg("CVX260717P00175000", "Sell to Open", qty));
    }

    @Test
    void resolvesRealContractQuantityForMultiContractOpen() {
        assertThat(PositionOutcomePostProcessorImpl.resolveOpenContracts(List.of(vertical(3))))
                .isEqualTo(3);
    }

    @Test
    void resolvesSingleContract() {
        assertThat(PositionOutcomePostProcessorImpl.resolveOpenContracts(List.of(vertical(1))))
                .isEqualTo(1);
    }

    @Test
    void fallsBackToOneWhenNoTastyItems() {
        OrderTxTableRow open = OrderTxTableRow.builder().comment("open").build();
        assertThat(PositionOutcomePostProcessorImpl.resolveOpenContracts(List.of(open)))
                .isEqualTo(1);
    }

    @Test
    void ignoresNonOpenRows() {
        OrderTxTableRow close = OrderTxTableRow.builder().comment("close")
                .tastyTxItems(List.of(leg("X", "Buy to Close", 9), leg("Y", "Sell to Close", 9)))
                .build();
        assertThat(PositionOutcomePostProcessorImpl.resolveOpenContracts(List.of(vertical(2), close)))
                .isEqualTo(2);
    }

    @Test
    void sumsScalingAcrossSeparateOpenRows() {
        // Scaled in over two opening rows: 2 then 1 contract of the same vertical -> 3 total.
        assertThat(PositionOutcomePostProcessorImpl
                .resolveOpenContracts(List.of(vertical(2), vertical(1))))
                .isEqualTo(3);
    }

    @Test
    void sumsScaledClipsWithinOneOpenRow() {
        // #464 shape: one OPEN order that filled in two clips (qty 2 + qty 1) of the SAME
        // 105/110 put spread -> 3 contracts. Each leg appears twice and must be summed.
        OrderTxTableRow open = openRow(
                leg("MRK260320P00105000", "Buy to Open", 2),
                leg("MRK260320P00110000", "Sell to Open", 2),
                leg("MRK260320P00105000", "Buy to Open", 1),
                leg("MRK260320P00110000", "Sell to Open", 1));
        assertThat(PositionOutcomePostProcessorImpl.resolveOpenContracts(List.of(open)))
                .isEqualTo(3);
    }

    @Test
    void maxRiskScalesWithContracts() {
        // CVX #567: width 10, 3 contracts, total credit 3.78 -> true max risk 2622 (not 622).
        assertThat(PositionOutcomePostProcessorImpl.computeMaxRisk(10.0, 3, 3.78))
                .isEqualTo(2622.0, org.assertj.core.api.Assertions.within(0.01));
        // Single contract unchanged: width 10, credit 1.98 -> 802.
        assertThat(PositionOutcomePostProcessorImpl.computeMaxRisk(10.0, 1, 1.98))
                .isEqualTo(802.0, org.assertj.core.api.Assertions.within(0.01));
    }
}
