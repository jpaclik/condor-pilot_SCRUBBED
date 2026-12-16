package com.jep.condors.gex.search.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.buildspreads.BuildSpreadKnobs;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;

class FilterCpiBlackoutTest {

    private EconCalendarService calendar;
    private FilterCpiBlackout stage;

    @BeforeEach
    void setUp() {
        calendar = mock(EconCalendarService.class);
        stage = new FilterCpiBlackout(calendar);
    }

    // ---- stage ordering ----

    @Test
    void runsImmediatelyAfterAssembly() {
        // Must run right after AssembleUiRows (order 6) and before the other
        // row filters (8-11) so a downstream-filter exception cannot bypass the blackout.
        assertThat(stage.stageOrder()).isEqualTo(7);
    }

    // ---- pure decision helper ----

    @Test
    void disabledNeverBlacksOut() {
        assertThat(FilterCpiBlackout.shouldBlackout(0.0, 0)).isFalse();
        assertThat(FilterCpiBlackout.shouldBlackout(0.0, 2)).isFalse();
    }

    @Test
    void blacksOutWithinThresholdInclusive() {
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, 0)).isTrue();
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, 1)).isTrue();
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, 3)).isTrue();
    }

    @Test
    void doesNotBlackOutBeyondThreshold() {
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, 4)).isFalse();
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, 30)).isFalse();
    }

    @Test
    void staleCalendarNeverBlacksOut() {
        assertThat(FilterCpiBlackout.shouldBlackout(3.0, -1)).isFalse();
    }

    // ---- stage behavior (driven through the public execute()) ----

    private SearchLedger ledgerWith(double cpiBlackoutDays, int rowCount) {
        SearchLedger ledger = new SearchLedger();
        ledger.setKnobs(new SearchKnobs(Map.of(
                BuildSpreadKnobs.CPI_BLACKOUT_DAYS.fullKey(), String.valueOf(cpiBlackoutDays))));
        List<UiSpreadCandidateRow> rows = new ArrayList<>();
        for (int i = 0; i < rowCount; i++) {
            rows.add(new UiSpreadCandidateRow());
        }
        ledger.setUiRows(rows);
        return ledger;
    }

    @Test
    void blackoutEmptiesRowsWhenCpiImminent() {
        when(calendar.daysUntilNext("CPI")).thenReturn(2L);
        SearchLedger ledger = ledgerWith(3.0, 2);

        StageResult result = stage.execute(ledger);

        assertThat(result.isFailed()).isFalse();
        assertThat(ledger.getUiRows()).isEmpty();
    }

    @Test
    void blackoutPushesEmptyTablePayloadToUi() {
        // The interactive staged-search UI renders the candidate table from each stage's
        // own StageResult.data payload (AssembleUiRows sets it at order 6). If the blackout
        // returns no data, the frontend leaves the pre-blackout table on screen. So the
        // blackout must emit an empty list to actively clear the displayed table.
        when(calendar.daysUntilNext("CPI")).thenReturn(2L);
        SearchLedger ledger = ledgerWith(3.0, 2);

        StageResult result = stage.execute(ledger);

        assertThat(result.getData()).isEqualTo(List.of());
    }

    @Test
    void passthroughWhenCpiFar() {
        when(calendar.daysUntilNext("CPI")).thenReturn(9L);
        SearchLedger ledger = ledgerWith(3.0, 2);

        StageResult result = stage.execute(ledger);

        assertThat(result.isFailed()).isFalse();
        assertThat(ledger.getUiRows()).hasSize(2);
    }

    @Test
    void passthroughWhenDisabled() {
        SearchLedger ledger = ledgerWith(0.0, 2);

        StageResult result = stage.execute(ledger);

        assertThat(result.isFailed()).isFalse();
        assertThat(ledger.getUiRows()).hasSize(2);
        verifyNoInteractions(calendar);
    }

    @Test
    void passthroughWhenCalendarStale() {
        when(calendar.daysUntilNext("CPI")).thenReturn(-1L);
        SearchLedger ledger = ledgerWith(3.0, 2);

        StageResult result = stage.execute(ledger);

        assertThat(result.isFailed()).isFalse();
        assertThat(ledger.getUiRows()).hasSize(2);
    }
}
