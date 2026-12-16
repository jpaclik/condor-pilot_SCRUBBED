package com.jep.condors.gex.maintain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.PositionsDataHelper;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.tw.shared.data.AccountContext;

@ExtendWith(MockitoExtension.class)
class DebitCloseExecutorTest {

    @Mock PositionsDataHelper positionsDataHelper;
    @Mock OrderRowRepository orderRowRepository;
    @Mock ProcessTastyOrderTxs processTastyOrderTxs;
    @InjectMocks DebitCloseExecutor executor;

    // QQQ-style PUT debit: bought 736 (near), sold 687 (far). Closing for a $20.00 credit.
    private DebitCloseExecutor.Result closePaperPutDebit() {
        AccountContext paper = new AccountContext(500L, true);
        return executor.close(paper, 582, "QQQ", "2026-07-31", 1, 736f, 687f, false, 20.00f);
    }

    @Test
    void closesPaperPutDebit_asSyntheticFilledCredit_withStcBoughtAndBtcSoldLegs() {
        when(positionsDataHelper.getOrderTxsContainer(500L, "QQQ", "2026-07-31")).thenReturn(null);

        DebitCloseExecutor.Result result = closePaperPutDebit();

        assertThat(result.ok()).isTrue();
        ArgumentCaptor<OrderRow> captor = ArgumentCaptor.forClass(OrderRow.class);
        verify(orderRowRepository).save(captor.capture());
        OrderRow saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo("Filled");
        var order = saved.getOrderObject();
        assertThat(order.getPriceEffect()).isEqualTo("Credit");
        assertThat(order.getLegs()).hasSize(2);
        assertThat(order.getLegs().get(0).getAction()).isEqualTo("Sell to Close"); // bought 736
        assertThat(order.getLegs().get(1).getAction()).isEqualTo("Buy to Close");  // sold 687
        verify(processTastyOrderTxs).process(any(AccountContext.class));
    }

    @Test
    void rejectsLiveAccount_neverClosesADebitOnLive() {
        AccountContext live = new AccountContext(100L, false);

        DebitCloseExecutor.Result result =
                executor.close(live, 582, "QQQ", "2026-07-31", 1, 736f, 687f, false, 20.00f);

        assertThat(result.ok()).isFalse();
        verify(orderRowRepository, never()).save(any());
        verify(processTastyOrderTxs, never()).process(any());
    }

    @Test
    void idempotentNoOp_whenContainerAlreadyClosed() {
        OrderTxsContainer closed = new OrderTxsContainer();
        closed.setStatus("Closed");
        when(positionsDataHelper.getOrderTxsContainer(500L, "QQQ", "2026-07-31")).thenReturn(closed);

        DebitCloseExecutor.Result result = closePaperPutDebit();

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("already");
        verify(orderRowRepository, never()).save(any());
        verify(processTastyOrderTxs, never()).process(any());
    }
}
