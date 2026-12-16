package com.jep.condors.gex.search.stage;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.econ.EconCalendarService;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.buildspreads.BuildSpreadKnobs;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.StageResult;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Hard entry blackout when a CPI print is imminent in the ECON window.
 *
 * When cpiBlackoutDays >= 1 (seeded 3.0 for ECON_* profiles) and a CPI print is 0..N
 * calendar days away, ALL candidate rows are cleared — which suppresses the UI table, the
 * alert feed, and bot entry (the scheduler runs all three off the returned row list).
 *
 * CPI only — FOMC/NFP are not gated. Runs immediately after AssembleUiRows (order 7),
 * ahead of the other row filters, so an exception in a downstream filter cannot bypass
 * the blackout: it clears the freshly-assembled candidate set.
 *
 * Basis (2026-07-10 backtest, PARAMS_V4, 2,435 PUT verticals): entering 0-3 days before a
 * CPI print = 70% win / +1.3% RoR vs 76% / +4.5% clean; not a quality or single-year
 * artifact. FOMC-imminent was a null (76% / +3.6% ≈ clean), so it is excluded.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class FilterCpiBlackout extends AbstractSearchStage {

    private final EconCalendarService econCalendarService;

    @Override public String stageKey()   { return "filter-cpi-blackout"; }
    @Override public String stageTitle() { return "Filter CPI Blackout"; }
    @Override public int stageOrder()    { return 7; }

    /**
     * Pure decision: blackout iff enabled (cpiBlackoutDays >= 1) and a CPI print is
     * 0..cpiBlackoutDays calendar days away. A negative daysUntilCpi (no CPI on the
     * calendar / stale) never blacks out.
     */
    static boolean shouldBlackout(double cpiBlackoutDays, long daysUntilCpi) {
        return cpiBlackoutDays >= 1.0
                && daysUntilCpi >= 0
                && daysUntilCpi <= cpiBlackoutDays;
    }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {

        double cpiBlackoutDays = ledger.getKnobs().get(BuildSpreadKnobs.CPI_BLACKOUT_DAYS);

        if (cpiBlackoutDays < 1.0) {
            buildOneLineLog(result, stageKey(), "disabled cpiBlackoutDays=0");
            result.setSummary("CPI blackout disabled");
            return;
        }

        long daysUntilCpi = econCalendarService.daysUntilNext("CPI");

        if (daysUntilCpi < 0) {
            log.warn("CPI_BLACKOUT calendar stale/exhausted (daysUntilCpi=-1) — NOT blacking out; "
                    + "extend EconCalendarService with upcoming CPI dates");
            buildOneLineLog(result, stageKey(), "skipped calendar-stale daysUntilCpi=-1");
            result.setSummary("CPI blackout skipped — calendar stale");
            return;
        }

        List<UiSpreadCandidateRow> rows = ledger.getUiRows();
        int before = rows == null ? 0 : rows.size();

        if (shouldBlackout(cpiBlackoutDays, daysUntilCpi)) {
            ledger.setUiRows(List.of());
            // Push an empty table payload so the interactive staged-search UI clears the
            // candidate table it rendered from AssembleUiRows (order 6). The scheduler path
            // reads ledger.getUiRows() directly and is already covered by the line above.
            result.setData(List.of());
            result.funnel("rows", 0);
            buildOneLineLog(result, stageKey(),
                    String.format("CPI_BLACKOUT suppressed=%d daysUntilCpi=%d thresholdDays=%d",
                            before, daysUntilCpi, (int) cpiBlackoutDays));
            result.setSummary("CPI blackout: suppressed " + before + " rows (CPI in " + daysUntilCpi + "d)");
        } else {
            result.funnel("rows", before);
            buildOneLineLog(result, stageKey(),
                    String.format("passthrough rows=%d daysUntilCpi=%d thresholdDays=%d",
                            before, daysUntilCpi, (int) cpiBlackoutDays));
            result.setSummary("No CPI blackout (CPI in " + daysUntilCpi + "d, threshold "
                    + (int) cpiBlackoutDays + "d)");
        }
    }
}
