package com.jep.condors.gex.maintain;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.GetOrders;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.response.MultipleOrdersResponse;
import com.jep.tw.shared.service.tasty.orders.response.OrdersList;

@ExtendWith(MockitoExtension.class)
class FastMonitorPositionsPreMarketTest {

    @Mock AnalyzeTastyPositions analyzeTastyPositions;
    @Mock IronCondorMonitorResponseRepository ironCondorMonitorResponseRepository;
    @Mock GetOrders getOrders;
    @Mock FastDefenseService fastDefenseService;
    @Mock OrderRowRepository orderRowRepository;

    @InjectMocks FastMonitorPositions sut;

    @BeforeEach
    void stubOrders() {
        // Stub live orders to return an empty list (LIVE account, not paper)
        MultipleOrdersResponse ordersResp = mock(MultipleOrdersResponse.class);
        OrdersList ordersList = mock(OrdersList.class);
        when(getOrders.getAllOrders(OrderType.Live)).thenReturn(ordersResp);
        when(ordersResp.getData()).thenReturn(ordersList);
        when(ordersList.getItems()).thenReturn(List.of());
    }

    private IronCondorMonitorResponse resp(int id, String symbol, RiskLevel overall, RiskLevel put, RiskLevel call) {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setPositionId(id);
        r.setUnderlyingSymbol(symbol);
        r.setOverallRisk(overall);
        r.setPutRisk(put);
        r.setCallRisk(call);
        r.setExpDate("2026-05-16");
        return r;
    }

    @Test
    void preMarketScan_callsHandleFastDangerForDangerPosition() {
        when(ironCondorMonitorResponseRepository.existsByPositionIdAndExpDate(anyInt(), any())).thenReturn(true);
        IronCondorMonitorResponse danger = resp(1, "SPY", RiskLevel.DANGER, RiskLevel.DANGER, RiskLevel.OK);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(danger));

        sut.preMarketScan(AccountContext.LIVE);

        verify(fastDefenseService).handleFastDanger(any(), any(), any(AccountContext.class));
        verify(fastDefenseService, never()).sendPreMarketWarnAlert(any(), any(AccountContext.class));
    }

    @Test
    void preMarketScan_sendsWarnAlertAndSkipsDefenseForWarnPosition() {
        when(ironCondorMonitorResponseRepository.existsByPositionIdAndExpDate(anyInt(), any())).thenReturn(true);
        IronCondorMonitorResponse warn = resp(2, "QQQ", RiskLevel.WARN, RiskLevel.WARN, RiskLevel.OK);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(warn));

        sut.preMarketScan(AccountContext.LIVE);

        verify(fastDefenseService).sendPreMarketWarnAlert(eq(warn), any(AccountContext.class));
        verify(fastDefenseService, never()).handleFastDanger(any(), any(), any(AccountContext.class));
    }

    @Test
    void preMarketScan_doesNothingForOkPosition() {
        // No existsByPositionIdAndExpDate stub needed — OK path hits `continue` before shouldPersistFast
        IronCondorMonitorResponse ok = resp(3, "IWM", RiskLevel.OK, RiskLevel.OK, RiskLevel.OK);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(ok));

        sut.preMarketScan(AccountContext.LIVE);

        verify(fastDefenseService, never()).handleFastDanger(any(), any(), any(AccountContext.class));
        verify(fastDefenseService, never()).sendPreMarketWarnAlert(any(), any(AccountContext.class));
    }
}
