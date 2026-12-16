package com.jep.condors.gex.search.stage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.data.expertpanel.ExpertActivitySummary;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.SingleSpreadRankedResult;
import com.jep.condors.gex.search.UiRowAssembler;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProfileDirection;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class AssembleUiRows extends AbstractSearchStage implements KnobProvider {

    private final UiRowAssembler uiRowAssembler;

    public static final TuningKnobDefinition<Integer> MAX_ROWS_PER_SYMBOL =
            TuningKnobDefinition.intKnob(
                    "assemble-ui-rows",
                    "maxRowsPerSymbol",
                    "Maximum candidate rows shown per underlying symbol (prevents same-symbol strike clustering)",
                    List.of(1, 2, 3),
                    2,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> MIN_BLEND_SCORE =
            TuningKnobDefinition.doubleKnob(
                    "assemble-ui-rows",
                    "minBlendScore",
                    "Minimum blended score to display a candidate",
                    List.of(0.50, 0.52, 0.55, 0.58, 0.60),
                    0.52,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    @Override
    public String stageKey() {
        return "assemble-ui-rows";
    }

    @Override
    public String stageTitle() {
        return "Assemble UI Rows";
    }

    @Override
    public int stageOrder() {
        return 6;
    }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {

        List<SingleSpreadRankedResult> results = ledger.getRankedSpreads();

        if (results == null || results.isEmpty()) {
            ledger.setUiRows(List.of());
            result.setSummary("No spreads to display");
            return;
        }

        SearchKnobs knobs = ledger.getKnobs();
        double minBlend = knobs.get(MIN_BLEND_SCORE);
        long minBlendCents = Math.round(minBlend * 100);
        int maxPerSymbol = knobs.get(MAX_ROWS_PER_SYMBOL);

        List<UiSpreadCandidateRow> rows =
                uiRowAssembler.buildUiRows(
                        results,
                        ledger.getUnderlyingPrices(),
                        ledger.getTechDataWarningSymbols()
                );

        Map<String, Long> earningsMap = ledger.getEarningsBySymbol();
        if (earningsMap != null) {
            for (UiSpreadCandidateRow row : rows) {
                Long dte2e = earningsMap.get(row.getSymbol());
                if (dte2e != null && dte2e > 0) {
                    row.setDaysToEarnings(dte2e.intValue());
                }
            }
        }

        Map<String, ExpertActivitySummary> expertMap = ledger.getExpertActivityBySymbol();
        if (expertMap != null && !expertMap.isEmpty()) {
            for (UiSpreadCandidateRow row : rows) {
                row.setExpertActivity(expertMap.get(row.getSymbol()));
            }
        }

        // Score cutoff (debit rows bypass the credit-scaled gate — see filterByScore)
        List<UiSpreadCandidateRow> filtered = filterByScore(rows, minBlendCents);
        // Per-symbol cap, applied separately per type
        List<UiSpreadCandidateRow> capped = capPerSymbol(filtered, maxPerSymbol);

        ledger.setUiRows(capped);
        result.funnel("results", capped.size());
        // Attach payload for UI
        result.setData(capped);

        result.diagnostic("spreadsInput", results.size());
        result.diagnostic("rowsBuilt", rows.size());
        result.diagnostic("rowsAfterScoreCutoff", filtered.size());
        result.diagnostic("rowsAfterSymbolCap", capped.size());

        String oneLiner = String.format("spreadsInput=%d, rowsBuilt=%d, rowsAfterScoreCutoff=%d, rowsAfterSymbolCap=%d minBlend=%.2f maxPerSymbol=%d",
                results.size(), rows.size(), filtered.size(), capped.size(), minBlend, maxPerSymbol);
        buildOneLineLog(result, stageKey(), oneLiner);
        result.setSummary("UI rows built: " + capped.size());
    }

    /** A candidate row is a directional DEBIT vertical when its positionType contains "debit". */
    private static boolean isDebitRow(UiSpreadCandidateRow r) {
        return r.getPositionType() != null && r.getPositionType().toLowerCase().contains("debit");
    }

    /**
     * Score cutoff. Credit rows use the credit-scaled minBlend gate. Debit rows are scored on a
     * different scale (expected return on risk), so the credit gate does not apply to them — keep
     * every debit row except the disqualified sentinel (-1.0); a legitimate debit score is always
     * > -0.98. Result is sorted best-first by blendedScore.
     */
    static List<UiSpreadCandidateRow> filterByScore(List<UiSpreadCandidateRow> rows, long minBlendCents) {
        return rows.stream()
                .filter(r -> {
                    Double bs = r.getBlendedScore();
                    if (bs == null) return false;
                    if (isDebitRow(r)) return bs > -0.99;
                    return Math.round(bs * 100) >= minBlendCents;
                })
                .sorted(Comparator.comparingDouble((UiSpreadCandidateRow r) -> r.getBlendedScore()).reversed())
                .toList();
    }

    /**
     * Per-symbol cap, applied SEPARATELY to credit and debit rows so the two scales never crowd
     * each other out of a symbol's slots. Assumes the input is already sorted best-first.
     */
    static List<UiSpreadCandidateRow> capPerSymbol(List<UiSpreadCandidateRow> filtered, int maxPerSymbol) {
        Map<String, Integer> counts = new HashMap<>();
        List<UiSpreadCandidateRow> capped = new ArrayList<>();
        for (UiSpreadCandidateRow row : filtered) {
            String key = row.getSymbol() + (isDebitRow(row) ? "|D" : "|C");
            int count = counts.getOrDefault(key, 0);
            if (count < maxPerSymbol) {
                capped.add(row);
                counts.put(key, count + 1);
            }
        }
        return capped;
    }
}
