package com.jep.condors.gex.defence;

import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.open.PositionMode;

/**
 * Maps a DebitSpreadMonitor decision onto the shared IronCondorMonitorResponse so debit
 * positions persist and render through the existing credit telemetry path (MonitorGexPositions),
 * distinguished by position_mode = DEBIT. Pure / no dependencies.
 *
 * Decision → response mapping:
 *   HOLD          -> decision "HOLD", exitTrigger NONE
 *   PROFIT_TARGET -> hitTargetProfit=true, decision "PROFIT_TARGET", exitTrigger PROFIT_TARGET
 *   CLOSE_DTE     -> decision "CLOSE (DTE_GATE)", exitTrigger DTE_GATE
 *   CLOSE_STALLED -> decision "CLOSE (STALLED)", exitTrigger CAPITAL
 */
@Component
public class DebitMonitorResponseMapper {

    public IronCondorMonitorResponse toResponse(
            int positionId,
            String symbol,
            String expDate,
            int dte,
            boolean isCall,
            double currentUnderlyingPrice,
            DebitSpreadMonitor.DebitMonitorResult result) {

        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setPositionMode(PositionMode.DEBIT);
        r.setPositionId(positionId);
        r.setUnderlyingSymbol(symbol);
        r.setExpDate(expDate);
        r.setDte(dte);
        r.setHasCallSpread(isCall);
        r.setHasPutSpread(!isCall);
        r.setCurrentUnderlyingPrice((float) currentUnderlyingPrice);
        r.setTimestamp(LocalDateTime.now().toString());
        r.setCapturedAt(Instant.now());

        r.setCurrentProfitDollars(result.profitDollars());
        r.setCurrentProfitPct(result.profitPct());

        String decisionText;
        switch (result.decision()) {
            case PROFIT_TARGET -> {
                decisionText = "PROFIT_TARGET";
                r.setHitTargetProfit(true);
                r.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.PROFIT_TARGET);
            }
            case CLOSE_DTE -> {
                decisionText = "CLOSE (DTE_GATE)";
                r.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.DTE_GATE);
            }
            case CLOSE_STALLED -> {
                decisionText = "CLOSE (STALLED)";
                r.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.CAPITAL);
            }
            default -> {
                decisionText = "HOLD";
                r.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.NONE);
            }
        }

        if (isCall) {
            r.setSpreadDecisionCall(decisionText);
            r.setSpreadDecisionPut("N/A");
        } else {
            r.setSpreadDecisionPut(decisionText);
            r.setSpreadDecisionCall("N/A");
        }
        return r;
    }
}
