package com.jep.condors.bot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.jep.condors.candidate.watch.WatcherGuards.TradingWindow;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;

@ExtendWith(MockitoExtension.class)
class BotExecutionServiceTest {

    @Mock BotService botService;
    @Mock BotPositionOpener positionOpener;
    @Mock ProcessTastyOrderTxs processTastyOrderTxs;
    @Mock SymbolPositionsRepository symbolPositionsRepository;
    @InjectMocks BotExecutionService service;

    private BotEntity aggressivePaperBot() {
        BotEntity bot = new BotEntity();
        bot.setId(3L);                        // userId() = 703
        bot.setName("Bot3");
        bot.setSearchProfile(BotSearchProfile.AGGRESSIVE);
        bot.setActive(true);
        bot.setScoreThreshold(0.60);
        bot.setMinPersistenceRuns(1);         // qualify on first run
        bot.setMaxOpenPositions(10);
        bot.setMaxPositionsPerSearch(1);
        bot.setAllowedGexBiases(null);        // no bias filter
        return bot;
    }

    private UiSpreadCandidateRow debitRow() {
        UiSpreadCandidateRow row = new UiSpreadCandidateRow();
        row.setSymbol("QQQ");
        row.setPositionType("Put debit");
        row.setBlendedScore(0.65);
        row.setGexBias("BEARISH");
        row.setEntryCandidateSnapshotId(11L);
        return row;
    }

    private UiSpreadCandidateRow creditRow() {
        UiSpreadCandidateRow row = new UiSpreadCandidateRow();
        row.setSymbol("SPY");
        row.setPositionType("Put spread");
        row.setBlendedScore(0.65);
        row.setGexBias("NEUTRAL");
        row.setEntryCandidateSnapshotId(12L);
        return row;
    }

    @BeforeEach
    void stubBotLookupAndCounts() {
        // userId() = 700 + id = 703 for the aggressivePaperBot
        when(botService.findActiveBots()).thenReturn(List.of(aggressivePaperBot()));
        when(symbolPositionsRepository.countOpenContainersByUserId(703L)).thenReturn(0);
        when(symbolPositionsRepository.findOpenSymbolsByUserId(703L)).thenReturn(Set.of());
    }

    @Test
    void skipsDebitRowsWhenBotDebitTradingDisabled() {
        // flag defaults false — bot must never open the debit row
        service.execute(List.of(debitRow()), BotSearchProfile.AGGRESSIVE, "2026-08-21", TradingWindow.GEX);

        verify(positionOpener, never()).openPosition(any(), any(), any());
    }

    @Test
    void opensDebitRowWhenBotDebitTradingEnabled() {
        ReflectionTestUtils.setField(service, "botDebitTradingEnabled", true);
        when(positionOpener.openPosition(any(), any(), any())).thenReturn(true);

        service.execute(List.of(debitRow()), BotSearchProfile.AGGRESSIVE, "2026-08-21", TradingWindow.GEX);

        ArgumentCaptor<UiSpreadCandidateRow> captor = ArgumentCaptor.forClass(UiSpreadCandidateRow.class);
        verify(positionOpener, times(1)).openPosition(any(), captor.capture(), any());
        assertThat(captor.getValue().getPositionType()).isEqualTo("Put debit");
    }

    @Test
    void opensCreditRowRegardlessOfDebitGate() {
        // flag defaults false — credit behavior must be unaffected by the debit gate
        when(positionOpener.openPosition(any(), any(), any())).thenReturn(true);

        service.execute(List.of(creditRow()), BotSearchProfile.AGGRESSIVE, "2026-08-21", TradingWindow.GEX);

        ArgumentCaptor<UiSpreadCandidateRow> captor = ArgumentCaptor.forClass(UiSpreadCandidateRow.class);
        verify(positionOpener, times(1)).openPosition(any(), captor.capture(), any());
        assertThat(captor.getValue().getPositionType()).isEqualTo("Put spread");
    }
}
