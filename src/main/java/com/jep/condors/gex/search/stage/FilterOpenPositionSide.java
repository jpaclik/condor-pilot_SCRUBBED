package com.jep.condors.gex.search.stage;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.WatchlistPositionFilter;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.StageResult;

import lombok.extern.slf4j.Slf4j;

/**
 * Removes candidates where the same side (PUT/CALL) already has a proximate open position
 * for that symbol. This allows iron-condor-style coverage: a PUT spread open on SPY does
 * not block a CALL spread candidate on SPY, and vice versa.
 *
 * Runs after FilterStopCooldown (stageOrder=8) and uses the side-aware position data
 * loaded by LoadSymbols (stage 2).
 */
@Component
@Slf4j
public class FilterOpenPositionSide extends AbstractSearchStage {

    @Override
    public String stageKey() { return "filter-open-position-side"; }

    @Override
    public String stageTitle() { return "Filter Open Position Side"; }

    @Override
    public int stageOrder() { return 9; }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {
        List<UiSpreadCandidateRow> rows = ledger.getUiRows();

        if (rows == null || rows.isEmpty()) {
            result.setSummary("No rows — nothing to filter");
            return;
        }

        Map<String, Map<String, Set<String>>> existingPositions = ledger.getExistingPositions();
        LocalDate targetExp = ledger.getExpirationDateLdt();

        if (existingPositions == null || existingPositions.isEmpty() || targetExp == null) {
            result.setData(rows);
            result.setSummary(rows.size() + " rows — no open positions to filter");
            return;
        }

        int proximityDays = ledger.getKnobs().get(LoadSymbols.POSITION_PROXIMITY_DAYS);

        List<UiSpreadCandidateRow> filtered = rows.stream()
                .filter(row -> !isBlockedBySameSide(row, existingPositions, targetExp, proximityDays))
                .toList();

        int removed = rows.size() - filtered.size();
        ledger.setUiRows(filtered);
        result.setData(filtered);
        result.funnel("rows", filtered.size());

        buildOneLineLog(result, stageKey(),
                String.format("input=%d output=%d removed=%d", rows.size(), filtered.size(), removed));
        result.setSummary("After open-position-side filter: " + filtered.size() + " rows");
    }

    private boolean isBlockedBySameSide(
            UiSpreadCandidateRow row,
            Map<String, Map<String, Set<String>>> existingPositions,
            LocalDate targetExp,
            int proximityDays) {

        Map<String, Set<String>> bySide = existingPositions.get(row.getSymbol());
        if (bySide == null) {
            return false;
        }

        String candidateSide = WatchlistPositionFilter.normalizeSide(row.getPositionType());

        // Check the candidate's own side and UNKNOWN (conservative: unknown blocks all sides)
        for (String side : List.of(candidateSide, "UNKNOWN")) {
            Set<String> exps = bySide.get(side);
            if (exps == null) continue;
            for (String expStr : exps) {
                long daysDiff = Math.abs(ChronoUnit.DAYS.between(LocalDate.parse(expStr), targetExp));
                if (daysDiff <= proximityDays) {
                    log.info("OPEN_POSITION_SIDE blocking {} {} — {} side has proximate open at {}",
                            row.getSymbol(), row.getPositionType(), side, expStr);
                    return true;
                }
            }
        }

        return false;
    }
}
