package com.jep.condors.gex.maintain;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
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

import com.jep.condors.bot.BotNameResolver;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.condors.service.TwilioService;
import com.jep.tw.shared.data.AccountContext;

@ExtendWith(MockitoExtension.class)
class MorningSummaryServiceTest {

    @Mock AnalyzeTastyPositions analyzeTastyPositions;
    @Mock TwilioService twilioService;
    @Mock UserPreferencesService prefsService;
    @Mock BotNameResolver botNameResolver;

    @InjectMocks MorningSummaryService sut;

    @BeforeEach
    void enablePref() {
        when(prefsService.getBoolean(anyLong(), anyString(), anyBoolean())).thenReturn(true);
        // lenient: prefDisabled tests return early before accountPrefix() is called
        lenient().when(botNameResolver.accountLabel(AccountContext.LIVE)).thenReturn("[LIVE] ");
        lenient().when(botNameResolver.accountLabel(AccountContext.PAPER)).thenReturn("[PAPER] ");
    }

    private IronCondorMonitorResponse resp(String symbol, String expDate, int dte,
                                           double riskPct, RiskLevel overall) {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setUnderlyingSymbol(symbol);
        r.setExpDate(expDate);
        r.setDte(dte);
        r.setRiskPctOfOpeningCredit(riskPct);
        r.setOverallRisk(overall);
        r.setPutRisk(overall == RiskLevel.DANGER ? RiskLevel.DANGER : RiskLevel.OK);
        r.setCallRisk(RiskLevel.OK);
        return r;
    }

    // ── sendMarketDaySummary ──────────────────────────────────────────────

    @Test
    void sendMarketDaySummary_noPositions_sendsNoOpenPositions() {
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of());

        sut.sendMarketDaySummary(AccountContext.LIVE);

        verify(twilioService).sendTextMessage("[LIVE] PRE-MKT: No open positions");
    }

    @Test
    void sendMarketDaySummary_allOk_sendsAllOkMessage() {
        IronCondorMonitorResponse ok1 = resp("SPY", "2026-05-16", 18, 0.42, RiskLevel.OK);
        IronCondorMonitorResponse ok2 = resp("QQQ", "2026-05-16", 18, 0.31, RiskLevel.OK);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(ok1, ok2));

        sut.sendMarketDaySummary(AccountContext.LIVE);

        verify(twilioService).sendTextMessage("[LIVE] PRE-MKT: 2 positions, all OK");
    }

    @Test
    void sendMarketDaySummary_mixedRisk_dangerBeforeWarn() {
        IronCondorMonitorResponse ok   = resp("IWM", "2026-05-16", 18,  0.50, RiskLevel.OK);
        IronCondorMonitorResponse warn = resp("QQQ", "2026-05-16", 12,  0.18, RiskLevel.WARN);
        IronCondorMonitorResponse dngr = resp("SPY", "2026-05-16",  8, -0.05, RiskLevel.DANGER);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(ok, warn, dngr));

        sut.sendMarketDaySummary(AccountContext.LIVE);

        verify(twilioService).sendTextMessage(
            "[LIVE] PRE-MKT: 3 positions, 1 OK | DANGER: SPY May16 8dte -5% | WARN: QQQ May16 12dte +18%"
        );
    }

    @Test
    void sendMarketDaySummary_prefDisabled_doesNotSend() {
        when(prefsService.getBoolean(anyLong(), anyString(), anyBoolean())).thenReturn(false);

        sut.sendMarketDaySummary(AccountContext.LIVE);

        verify(analyzeTastyPositions, never()).processPositions(anyBoolean(), any(AccountContext.class));
        verify(twilioService, never()).sendTextMessage(anyString());
    }

    // ── sendHolidaySummary ────────────────────────────────────────────────

    @Test
    void sendHolidaySummary_withPositions_sendsCount() {
        IronCondorMonitorResponse p1 = resp("SPY", "2026-05-16", 18, 0.42, RiskLevel.OK);
        IronCondorMonitorResponse p2 = resp("QQQ", "2026-05-16", 18, 0.31, RiskLevel.OK);
        IronCondorMonitorResponse p3 = resp("IWM", "2026-05-16", 18, 0.25, RiskLevel.OK);
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of(p1, p2, p3));

        sut.sendHolidaySummary(AccountContext.LIVE);

        verify(twilioService).sendTextMessage("[LIVE] HOLIDAY: Markets closed. 3 open positions.");
    }

    @Test
    void sendHolidaySummary_noPositions_sendsNoOpenPositions() {
        when(analyzeTastyPositions.processPositions(eq(false), any(AccountContext.class))).thenReturn(List.of());

        sut.sendHolidaySummary(AccountContext.LIVE);

        verify(twilioService).sendTextMessage("[LIVE] HOLIDAY: Markets closed. No open positions.");
    }

    @Test
    void sendHolidaySummary_prefDisabled_doesNotSend() {
        when(prefsService.getBoolean(anyLong(), anyString(), anyBoolean())).thenReturn(false);

        sut.sendHolidaySummary(AccountContext.LIVE);

        verify(twilioService, never()).sendTextMessage(anyString());
    }
}
