package com.jep.condors.gex.open;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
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
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.tw.shared.data.AccountContext;

/**
 * Manual (UI "Open") debit opener. Mirrors BotPositionOpenerDebitTest: a paper debit is a synthetic
 * "Filled" OrderRow with Debit effect + BTO(bought)/STO(sold) legs, never sent to the Tasty API.
 * Adds the paper-only guard that the manual path needs (the search only emits debit rows on paper,
 * but the open endpoint enforces it defensively too).
 */
@ExtendWith(MockitoExtension.class)
class ManualDebitPositionOpenerTest {

    @Mock OrderRowRepository orderRowRepository;
    @Mock EntryCandidateSnapshotRepository snapshotRepository;
    @Mock ProcessTastyOrderTxs processTastyOrderTxs;
    @InjectMocks ManualDebitPositionOpener opener;

    // QQQ-style PUT debit: sold 687 / bought 736, debit $13.77.
    private ManualDebitPositionOpener.Result openPaperPutDebit() {
        AccountContext paper = new AccountContext(500L, true);
        return opener.open(paper, "QQQ", "2026-07-31", 1, 687f, 736f, 13.77f, false, 9L);
    }

    @Test
    void opensPaperPutDebit_asSyntheticFilledOrder_withDebitEffectAndStoBtoLegs() {
        when(snapshotRepository.findById(9L)).thenReturn(Optional.empty());

        ManualDebitPositionOpener.Result result = openPaperPutDebit();

        assertThat(result.ok()).isTrue();
        ArgumentCaptor<OrderRow> captor = ArgumentCaptor.forClass(OrderRow.class);
        verify(orderRowRepository).save(captor.capture());
        OrderRow saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo("Filled");
        var order = saved.getOrderObject();
        assertThat(order.getPriceEffect()).isEqualTo("Debit");
        assertThat(order.getLegs()).hasSize(2);
        assertThat(order.getLegs().get(0).getAction()).isEqualTo("Buy to Open");  // bought 736
        assertThat(order.getLegs().get(1).getAction()).isEqualTo("Sell to Open"); // sold 687
        // Synced into SymbolPositions so the monitor can pick it up.
        verify(processTastyOrderTxs).process(any(AccountContext.class));
    }

    @Test
    void rejectsLiveAccount_neverOpensADebitOnLive() {
        AccountContext live = new AccountContext(100L, false);

        ManualDebitPositionOpener.Result result =
                opener.open(live, "QQQ", "2026-07-31", 1, 687f, 736f, 13.77f, false, 9L);

        assertThat(result.ok()).isFalse();
        verify(orderRowRepository, never()).save(any());
        verify(processTastyOrderTxs, never()).process(any());
    }

    @Test
    void rejectsNonPositiveDebit() {
        AccountContext paper = new AccountContext(500L, true);

        ManualDebitPositionOpener.Result result =
                opener.open(paper, "QQQ", "2026-07-31", 1, 687f, 736f, 0f, false, 9L);

        assertThat(result.ok()).isFalse();
        verify(orderRowRepository, never()).save(any());
    }

    private static <T> T any(Class<T> c) { return org.mockito.ArgumentMatchers.any(c); }
    private static <T> T any() { return org.mockito.ArgumentMatchers.any(); }
}
