package com.jep.condors.bot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;

@ExtendWith(MockitoExtension.class)
class BotPositionOpenerDebitTest {

    @Mock OrderRowRepository orderRowRepository;
    @Mock EntryCandidateSnapshotRepository snapshotRepository;
    @InjectMocks BotPositionOpener opener;

    private BotEntity paperBot() {
        BotEntity bot = new BotEntity();
        bot.setId(1L);                 // userId() = 700 + id
        bot.setName("DebitBot");
        // contractMultiplier (1) and slippagePct (0) defaults are fine
        return bot;
    }

    private UiSpreadCandidateRow callDebitRow() {
        UiSpreadCandidateRow row = new UiSpreadCandidateRow();
        row.setSymbol("ABC");
        row.setPositionType("Call debit");
        row.setCallStrikes("110/105");   // sold(short)/bought(long)
        row.setCallCredit("$2.00");        // debit magnitude (positive)
        row.setBlendedScore(0.60);
        row.setGexBias("BULLISH");
        row.setGexRisk(0.50);
        row.setEntryCandidateSnapshotId(7L);
        return row;
    }

    @Test
    void opensPaperDebitOrderWithDebitEffectAndBtoStoLegs() {
        when(snapshotRepository.findById(7L)).thenReturn(Optional.empty());

        boolean ok = opener.openPosition(paperBot(), callDebitRow(), "2026-08-21");

        assertThat(ok).isTrue();
        ArgumentCaptor<OrderRow> captor = ArgumentCaptor.forClass(OrderRow.class);
        verify(orderRowRepository).save(captor.capture());
        var order = captor.getValue().getOrderObject();
        assertThat(order.getPriceEffect()).isEqualTo("Debit");
        assertThat(order.getLegs()).hasSize(2);
        assertThat(order.getLegs().get(0).getAction()).isEqualTo("Buy to Open");  // bought 105
        assertThat(order.getLegs().get(1).getAction()).isEqualTo("Sell to Open"); // sold 110
    }
}
