package com.jep.condors.gex.search.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.gex.entry.regime.MarketRegimeGateV2.MarketRegimeDecision;
import com.jep.condors.gex.entry.regime.MarketRegimeGateV2.MarketRegimeLabel;
import com.jep.condors.gex.entry.regime.MarketRegimeService;
import com.jep.condors.gex.search.stage.buildspreads.BuildSpreadKnobs;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;

/**
 * The regime banner is fed from this stage's diagnostics (order 1). It must surface the
 * CPI-blackout state so the banner can stop recommending entries while the blackout
 * (stage 7) is suppressing every candidate. The blackout decision itself is the shared
 * {@link FilterCpiBlackout#shouldBlackout} helper — this stage only exposes it early.
 */
class MarketRegimeTest {

    private MarketRegimeService regimeService;
    private EconCalendarService calendar;
    private MarketRegime stage;

    @BeforeEach
    void setUp() {
        regimeService = mock(MarketRegimeService.class);
        calendar = mock(EconCalendarService.class);
        stage = new MarketRegime(regimeService, calendar);
    }

    private static MarketRegimeDecision favorablePutsOnly() {
        return new MarketRegimeDecision(
                true, false, false,
                MarketRegimeLabel.STABLE_POSITIVE,
                List.of("Uptrend"),
                null, null, false);
    }

    private SearchLedger ledgerWith(double cpiBlackoutDays) {
        SearchLedger ledger = new SearchLedger();
        ledger.setExpirationDate("2026-08-21");
        ledger.setKnobs(new SearchKnobs(Map.of(
                BuildSpreadKnobs.CPI_BLACKOUT_DAYS.fullKey(), String.valueOf(cpiBlackoutDays))));
        return ledger;
    }

    @Test
    void exposesCpiBlackoutDiagnosticsWhenImminent() {
        when(regimeService.getMarketRegimeDecision(anyString(), any())).thenReturn(favorablePutsOnly());
        when(calendar.daysUntilNext("CPI")).thenReturn(1L);

        StageResult result = stage.execute(ledgerWith(3.0));

        assertThat(result.getDiagnostics()).containsEntry("cpiBlackout", true);
        assertThat(result.getDiagnostics()).containsEntry("daysUntilCpi", 1L);
    }

    @Test
    void noBlackoutWhenCpiFar() {
        when(regimeService.getMarketRegimeDecision(anyString(), any())).thenReturn(favorablePutsOnly());
        when(calendar.daysUntilNext("CPI")).thenReturn(9L);

        StageResult result = stage.execute(ledgerWith(3.0));

        assertThat(result.getDiagnostics()).containsEntry("cpiBlackout", false);
        assertThat(result.getDiagnostics()).containsEntry("daysUntilCpi", 9L);
    }

    @Test
    void doesNotQueryCalendarWhenBlackoutDisabled() {
        when(regimeService.getMarketRegimeDecision(anyString(), any())).thenReturn(favorablePutsOnly());

        StageResult result = stage.execute(ledgerWith(0.0));

        assertThat(result.getDiagnostics()).containsEntry("cpiBlackout", false);
        verify(calendar, never()).daysUntilNext(any());
    }
}
