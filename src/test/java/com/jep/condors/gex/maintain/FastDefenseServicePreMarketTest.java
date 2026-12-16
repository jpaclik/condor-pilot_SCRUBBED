package com.jep.condors.gex.maintain;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.bot.BotNameResolver;
import com.jep.condors.gex.defence.GexCondorDefenseAdvisor;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;

@ExtendWith(MockitoExtension.class)
class FastDefenseServicePreMarketTest {

    @Mock ManageTextAlerts manageTextAlerts;
    @Mock UserPreferencesService prefsService;
    @Mock FastDefenseStateRepository stateRepo;
    @Mock GexCondorDefenseAdvisor defenseAdvisor;
    @Mock FastRollExecutor rollExecutor;
    @Mock FastCloseExecutor closeExecutor;
    @Mock ProfitTargetExecutionGuard profitTargetGuard;
    @Mock GetQuotes getQuotes;
    @Mock BotNameResolver botNameResolver;

    @InjectMocks FastDefenseService sut;

    @Test
    void sendPreMarketWarnAlert_sendsTextForWarnPosition() {
        when(prefsService.getBoolean(anyLong(), anyString(), any(Boolean.class))).thenReturn(true);
        when(prefsService.getInt(anyLong(), anyString(), any(Integer.class))).thenReturn(0);
        when(prefsService.getDouble(anyLong(), anyString(), any(Double.class))).thenReturn(0.08);
        when(botNameResolver.accountLabel(any(AccountContext.class))).thenReturn("[LIVE] ");

        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setPositionId(42);
        resp.setUnderlyingSymbol("SPY");
        resp.setPutRisk(RiskLevel.WARN);
        resp.setCallRisk(RiskLevel.OK);
        resp.setOverallRisk(RiskLevel.WARN);

        sut.sendPreMarketWarnAlert(resp, AccountContext.LIVE);

        verify(manageTextAlerts).sendAlert(
                anyString(),
                anyLong(),
                any(FastDefenseConfig.class),
                anyLong()
        );
    }

    @Test
    void sendPreMarketWarnAlert_doesNotSendForOkPosition() {
        IronCondorMonitorResponse resp = new IronCondorMonitorResponse();
        resp.setPositionId(99);
        resp.setUnderlyingSymbol("QQQ");
        resp.setPutRisk(RiskLevel.OK);
        resp.setCallRisk(RiskLevel.OK);
        resp.setOverallRisk(RiskLevel.OK);

        sut.sendPreMarketWarnAlert(resp, AccountContext.LIVE);

        verify(manageTextAlerts, never()).sendAlert(anyString(), anyLong(), any(), anyLong());
    }
}
