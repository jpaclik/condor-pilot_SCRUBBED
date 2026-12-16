package com.jep.condors.gex.search.stage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.StageResult;

import lombok.extern.slf4j.Slf4j;

/**
 * Hard blocks entries where the GEX regime directly opposes the spread direction
 * with no wall to contain price movement.
 *
 * Rules:
 *   - CALL_VERTICAL + BULLISH GEX + no call wall → blocked (G2)
 *   - PUT_VERTICAL  + BEARISH GEX + no put wall  → blocked (G2)
 *   - PUT_VERTICAL  + RSI OVERBOUGHT              → blocked (G3)
 *   - CALL_VERTICAL + SMA PULLBACK                → blocked (G4)
 *   - PUT_VERTICAL  + BULLISH GEX + no call wall  → blocked (G5)
 *
 * G5 evidence (2026-06-13, n=16 callConf=0): 75% stop rate, avg −25.5% P&L.
 * z=2.71 vs strong-wall cohort (14.3% stop, +18.5%), p=0.007. Threshold cleared.
 *
 * Runs after FilterOpenPositionSide (stageOrder=9). Operating on the already-scored
 * row list means blended scores don't matter here — these are structural disqualifiers
 * that the soft adverseGexBiasPenalty (0.88×) proved insufficient to block.
 *
 * Evidence (G2): NVDA 2026-05-05 CALL_VERTICAL, gex_bias=BULLISH, call_wall_confidence=0,
 * placement_mode=UNANCHORED, blended_score=0.606 — shadow trade reached -259% final PnL.
 * Evidence (G3): RSI OVERBOUGHT max drag on blended score is ~4.5% (RSI=30% of tech, tech=15%
 * of blend); MACD can fully offset it — soft signal proved insufficient.
 * Evidence (G4): 6/6 CALL_VERTICAL + PULLBACK positions stopped across live and paper in June 2026
 * cohort. computeTrendAlignmentMultiplier treats PULLBACK as mildContra (0.93–1.00×) — insufficient
 * to prevent surfacing. PULLBACK means underlying is retracing below SMA; opening a call spread
 * into that move is directly adversarial from entry.
 */
@Component
@Slf4j
public class FilterRegimeConflicts extends AbstractSearchStage {

    private static final String CALL_SPREAD = "Call spread";
    private static final String PUT_SPREAD  = "Put spread";

    @Override
    public String stageKey()   { return "filter-regime-conflicts"; }

    @Override
    public String stageTitle() { return "Filter Regime Conflicts"; }

    @Override
    public int stageOrder()    { return 11; }

    @Override
    protected void executeStage(SearchLedger ledger, StageResult result) {
        List<UiSpreadCandidateRow> rows = ledger.getUiRows();

        if (rows == null || rows.isEmpty()) {
            result.setSummary("No rows — nothing to filter");
            return;
        }

        Map<String, GexContext>             gexBySymbol          = ledger.getGexBySymbol();
        Map<String, Double>                 callWallConfBySymbol  = ledger.getCallWallConfBySymbol();
        Map<String, Double>                 putWallConfBySymbol   = ledger.getPutWallConfBySymbol();
        Map<String, TechnicalRegimeSnapshot> techBySymbol         = ledger.getTechSnapshotBySymbol();

        List<UiSpreadCandidateRow> passed  = new ArrayList<>();
        int blocked = 0;

        for (UiSpreadCandidateRow row : rows) {
            String symbol = row.getSymbol();
            String type   = row.getPositionType();

            GexContext gex = gexBySymbol != null ? gexBySymbol.get(symbol) : null;
            if (gex == null) {
                passed.add(row);
                continue;
            }

            GexBias bias = gex.bias();

            if (CALL_SPREAD.equalsIgnoreCase(type) && bias == GexBias.BULLISH) {
                Double callConf = callWallConfBySymbol != null ? callWallConfBySymbol.get(symbol) : null;
                if (callConf == null || callConf <= 0.0) {
                    log.info("REGIME_CONFLICT blocking {} {} — BULLISH GEX + no call wall (callConf={})",
                            symbol, type, callConf);
                    blocked++;
                    continue;
                }
            }

            if (PUT_SPREAD.equalsIgnoreCase(type) && bias == GexBias.BEARISH) {
                Double putConf = putWallConfBySymbol != null ? putWallConfBySymbol.get(symbol) : null;
                if (putConf == null || putConf <= 0.0) {
                    log.info("REGIME_CONFLICT blocking {} {} — BEARISH GEX + no put wall (putConf={})",
                            symbol, type, putConf);
                    blocked++;
                    continue;
                }
            }

            if (PUT_SPREAD.equalsIgnoreCase(type)) {
                TechnicalRegimeSnapshot tech = techBySymbol != null ? techBySymbol.get(symbol) : null;
                if (tech != null && "OVERBOUGHT".equals(tech.rsiBucket())) {
                    log.info("REGIME_CONFLICT blocking {} {} — RSI OVERBOUGHT",
                            symbol, type);
                    blocked++;
                    continue;
                }
            }

            if (CALL_SPREAD.equalsIgnoreCase(type)) {
                TechnicalRegimeSnapshot tech = techBySymbol != null ? techBySymbol.get(symbol) : null;
                if (tech != null && "PULLBACK".equals(tech.smaRegime())) {
                    log.info("REGIME_CONFLICT blocking {} {} — CALL_VERTICAL in SMA PULLBACK regime",
                            symbol, type);
                    blocked++;
                    continue;
                }
            }

            // G5: PUT_VERTICAL + BULLISH GEX + no call wall
            // Data (2026-06-13, n=16): 75% stop, avg −25.5% P&L; z=2.71, p=0.007 vs strong wall.
            if (PUT_SPREAD.equalsIgnoreCase(type) && bias == GexBias.BULLISH) {
                Double callConf = callWallConfBySymbol != null ? callWallConfBySymbol.get(symbol) : null;
                if (callConf == null || callConf <= 0.0) {
                    log.info("REGIME_CONFLICT blocking {} {} — BULLISH GEX + no call wall (G5, callConf={})",
                            symbol, type, callConf);
                    blocked++;
                    continue;
                }
            }

            passed.add(row);
        }

        ledger.setUiRows(passed);
        result.setData(passed);
        result.funnel("rows", passed.size());

        buildOneLineLog(result, stageKey(),
                String.format("input=%d output=%d blocked=%d", rows.size(), passed.size(), blocked));
        result.setSummary("After regime-conflict filter: " + passed.size() + " rows (" + blocked + " blocked)");
    }
}
