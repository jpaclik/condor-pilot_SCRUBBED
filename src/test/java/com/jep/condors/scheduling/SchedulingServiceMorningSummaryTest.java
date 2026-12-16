package com.jep.condors.scheduling;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import com.jep.condors.bot.BotAccountContextProvider;
import com.jep.condors.data.ordertxs.EntryLinkReconciliationService;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.gex.maintain.FastMonitorPositions;
import com.jep.condors.gex.maintain.MonitorGexPositions;
import com.jep.condors.gex.maintain.MorningSummaryService;
import com.jep.condors.gex.wall.WatchlistGexCaptureService;
import com.jep.condors.orders.PollOrderRows;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.condors.shortterm.OneDteGexScanner;
import com.jep.condors.shortterm.OneDteSeederService;
import com.jep.tw.shared.data.AccountContext;

@ExtendWith(MockitoExtension.class)
class SchedulingServiceMorningSummaryTest {

    @Mock MarketCalendarHelper marketCalendarHelper;
    @Mock PollOrderRows pollOrderRows;
    @Mock ProcessTastyOrderTxs processTastyOrderTxs;
    @Mock AnalyzeTastyPositions analyzeTastyPositions;
    @Mock MonitorGexPositions monitorGexPositions;
    @Mock FastMonitorPositions fastMonitorPositions;
    @Mock EntryLinkReconciliationService entryLinkReconciliationService;
    @Mock OneDteGexScanner oneDteGexScanner;
    @Mock OneDteSeederService oneDteSeederService;
    @Mock WatchlistGexCaptureService watchlistGexCaptureService;
    @Mock MorningSummaryService morningSummaryService;
    @Mock BotAccountContextProvider botAccountContextProvider;

    @InjectMocks SchedulingService sut;

    @Test
    void preMarketGapCheck_marketDay_callsScanThenSummary() {
        when(marketCalendarHelper.isMarketDay(any(LocalDate.class))).thenReturn(true);
        when(botAccountContextProvider.getActiveBotContexts()).thenReturn(List.of());

        sut.preMarketGapCheck();

        verify(fastMonitorPositions, times(2)).preMarketScan(any(AccountContext.class));
        verify(morningSummaryService, times(2)).sendMarketDaySummary(any(AccountContext.class));
        verify(morningSummaryService, never()).sendHolidaySummary(any(AccountContext.class));
    }

    @Test
    void preMarketGapCheck_holiday_callsHolidaySummaryAndSkipsScan() {
        when(marketCalendarHelper.isMarketDay(any(LocalDate.class))).thenReturn(false);

        sut.preMarketGapCheck();

        verify(morningSummaryService, times(2)).sendHolidaySummary(any(AccountContext.class));
        verify(fastMonitorPositions, never()).preMarketScan(any(AccountContext.class));
        verify(morningSummaryService, never()).sendMarketDaySummary(any(AccountContext.class));
    }
}
