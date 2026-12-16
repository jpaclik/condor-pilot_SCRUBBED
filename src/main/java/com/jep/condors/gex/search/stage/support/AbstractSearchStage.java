package com.jep.condors.gex.search.stage.support;

import java.io.PrintWriter;
import java.io.StringWriter;

import com.jep.condors.gex.search.stage.SearchLedger;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public abstract class AbstractSearchStage {

    public abstract String stageKey();
    
    public abstract String stageTitle();

    public abstract int stageOrder();

    protected abstract void executeStage(SearchLedger ledger, StageResult result) throws Exception;

    public final StageResult execute(SearchLedger ledger) {

        StageResult result = new StageResult(stageKey(),stageTitle());
        
        log.trace("KNOBS stage={}", stageKey());

        ledger.getKnobs().getRaw().forEach((k,v) ->
            log.trace("KNOB {}={}", k, v)
        );
        try {
        	
            executeStage(ledger, result);
            ledger.mergeFunnel(result.getFunnel());

        } catch (Exception ex) {
            result.setFailed(true);
            result.setSummary("stage exception: " + ex.getMessage());
            // Log the stack trace
            log.error("SEARCH_STAGE FAILED stage={} message={}", stageKey(), ex.getMessage(), ex);
            // Return full info to the client
            StringWriter sw = new StringWriter();
            ex.printStackTrace(new PrintWriter(sw));
            result.getDiagnostics().put("stackTrace", sw.toString());
        } finally {

            result.finish();

            String logLine = result.getOneLineLog() + " elapsedMs=" + result.elapsedMs();

            result.setOneLineLog(logLine);

            log.info(logLine);

            ledger.getStagesCompleted().add(stageKey());
            ledger.getStageDurations().put(stageKey(), result.elapsedMs());
            ledger.getStageResults().put(stageKey(), result);
        }
        result.replaceFunnel(ledger.getSearchFunnel());
        return result;
    }

    protected static final String LOG_LINE_PREFIX = "SEARCH_STAGE";

    protected void buildOneLineLog(StageResult result, String stageKey, String details) {

        String logLine =
                LOG_LINE_PREFIX +
                " stage=" + stageKey +
                " " + details;

        result.setOneLineLog(logLine);
    }
}