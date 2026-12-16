package com.jep.condors.gex.search.stage;

import java.util.List;

import org.springframework.stereotype.Component;

import com.jep.condors.analytics.outcome.StopCooldownGate;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.StageResult;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Removes trading candidates where the symbol+direction is within the
 * stop-out cooldown window (5 calendar days after a STOP_LOSS exit).
 *
 * Runs after AssembleUiRows (stageOrder=6) so it operates on the already-
 * scored, already-filtered row list.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class FilterStopCooldown extends AbstractSearchStage {

    private final StopCooldownGate stopCooldownGate;

    @Override
    public String stageKey() { return "filter-stop-cooldown"; }

    @Override
    public String stageTitle() { return "Filter Stop Cooldown"; }

    @Override
    public int stageOrder() { return 8; }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {
        List<UiSpreadCandidateRow> rows = ledger.getUiRows();

        if (rows == null || rows.isEmpty()) {
            result.setSummary("No rows — nothing to filter");
            return;
        }

        stopCooldownGate.refresh(ledger.getAccountContext().userId());

        List<UiSpreadCandidateRow> filtered = rows.stream()
                .filter(row -> {
                    boolean blocked = stopCooldownGate.isBlocked(
                            row.getSymbol(), row.getPositionType());
                    if (blocked) {
                        log.info("STOP_COOLDOWN blocking {} {} from trading candidates",
                                row.getSymbol(), row.getPositionType());
                    }
                    return !blocked;
                })
                .toList();

        ledger.setUiRows(filtered);
        result.funnel("rows", filtered.size());
        result.setData(filtered);

        buildOneLineLog(result, stageKey(),
                String.format("input=%d output=%d removed=%d",
                        rows.size(), filtered.size(), rows.size() - filtered.size()));
        result.setSummary("After cooldown filter: " + filtered.size() + " rows");
    }
}
