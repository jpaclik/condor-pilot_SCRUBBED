package com.jep.condors.candidate.watch;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.analytics.shadow.ShadowTradeSeederService;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.WatchlistPositionFilter;
import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.AccountContext;

@ExtendWith(MockitoExtension.class)
class ExceptionalCandidateWatcherDebitTest {

    @Mock AlertLatch alertLatch;
    @Mock ShadowTradeSeederService shadowTradeSeederService;
    @Mock UserPreferencesService prefsService;
    @Mock WatchlistPositionFilter watchlistPositionFilter;
    @InjectMocks ExceptionalCandidateWatcher watcher;

    @BeforeEach
    void stubPrefsAndPositions() {
        when(prefsService.getDouble(anyLong(), eq(PrefKeys.SHADOW_THRESHOLD), anyDouble())).thenReturn(0.60);
        when(prefsService.getDouble(anyLong(), eq(PrefKeys.EXCELLENT_THRESHOLD), anyDouble())).thenReturn(0.65);
        when(prefsService.getInt(anyLong(), eq(PrefKeys.STRONG_PERSISTENCE), anyInt())).thenReturn(3);
        when(prefsService.getDouble(anyLong(), eq(PrefKeys.FD_MIN_OTM_PCT), anyDouble())).thenReturn(5.0);
        when(prefsService.getDouble(anyLong(), eq(PrefKeys.FD_NO_GEX_MIN_OTM_PCT), anyDouble())).thenReturn(6.0);
        when(prefsService.getDouble(anyLong(), eq(PrefKeys.FD_MAX_SHORT_DELTA_ABS), anyDouble())).thenReturn(0.30);
        when(watchlistPositionFilter.loadExistingPositions(any())).thenReturn(new HashMap<>());
    }

    private UiSpreadCandidateRow row(String symbol, String positionType) {
        UiSpreadCandidateRow r = new UiSpreadCandidateRow();
        r.setSymbol(symbol);
        r.setPositionType(positionType);
        r.setBlendedScore(0.62);   // >= shadow (0.60), < excellent (0.65): shadow-only, no alert path
        r.setDte(45);              // persistence relaxed at 44-45 DTE
        r.setEntryCandidateSnapshotId(1L);
        return r;
    }

    /** Evaluate the given rows across several distinct runs so persistence is satisfied. */
    private void evaluateSeveralRuns(List<UiSpreadCandidateRow> rows) {
        Instant base = Instant.parse("2026-07-07T14:00:00Z");
        for (int i = 0; i < 3; i++) {
            watcher.evaluate(rows, AccountContext.PAPER, base.plusSeconds(i * 60L));
        }
    }

    @Test
    void debitCandidateIsNeverShadowSeeded() {
        evaluateSeveralRuns(List.of(row("QQQ", "Put debit")));

        verify(shadowTradeSeederService, never()).seedFromAlert(any());
    }

    @Test
    void creditCandidateIsStillShadowSeeded() {
        evaluateSeveralRuns(List.of(row("SPY", "Put spread")));

        verify(shadowTradeSeederService, atLeastOnce()).seedFromAlert(any());
    }
}
