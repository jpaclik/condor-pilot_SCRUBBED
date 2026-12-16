package com.jep.condors.gex.maintain;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.jep.condors.gex.defence.CondorDefenseDecision;
import com.jep.condors.gex.defence.DefensiveExecutionMode;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Panic-closes all open positions matching the requested side.
 *
 * First attempt: AGGRESSIVE_LIMIT (mid + $0.05).
 * Automatic escalation after {@code escalationSeconds} seconds: MARKET (mid + $0.15)
 * for any position whose positionId was in the original submission set and is still open.
 *
 * Each submitted position is persisted to the monitor timeline with
 * ExitTrigger.EMERGENCY so the ML pipeline can distinguish panic exits from
 * normal defense closes. If MARKET escalation fires, emergencyMarketEscalated
 * is set on the same row.
 *
 * Escalation is skipped in paper mode (paper positions do not disappear after
 * a close order, so the escalation would double-submit every position).
 *
 * Escalation is also skipped if the market is closed at the time it fires.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmergencyCloseService {

    private final AnalyzeTastyPositions analyzeTastyPositions;
    private final FastCloseExecutor fastCloseExecutor;
    private final IronCondorMonitorResponseRepository monitorRepo;
    private final SessionBean sessionBean;

    @Value("${app.emergency-close.escalation-seconds:90}")
    private int escalationSeconds;

    private static final ZoneId ET = ZoneId.of("America/New_York");
    private static final LocalTime MARKET_END = LocalTime.of(16, 0);

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "emergency-close-escalation");
                t.setDaemon(true);
                return t;
            });

    private final AtomicBoolean escalationPending = new AtomicBoolean(false);

    public enum CloseSide { PUT, CALL, ALL }

    public record EmergencyCloseResult(int submitted, List<String> symbols) {}

    /**
     * Submits AGGRESSIVE_LIMIT close orders for all positions matching {@code side},
     * stamps each with ExitTrigger.EMERGENCY, persists to the monitor timeline,
     * then schedules a MARKET escalation.
     */
    public EmergencyCloseResult closeAll(CloseSide side) {
        AccountContext ctx = AccountContext.from(sessionBean);
        List<IronCondorMonitorResponse> responses = analyzeTastyPositions.processPositions(true, ctx);
        List<String> submittedSymbols    = new ArrayList<>();
        List<Integer> submittedIds       = new ArrayList<>();
        List<Long>   savedRowIds         = new ArrayList<>();

        for (IronCondorMonitorResponse resp : responses) {
            CondorDefenseDecision decision = decisionForSide(side, resp);
            if (decision == null) {
                continue;
            }

            log.warn("EMERGENCY CLOSE posId={} symbol={} side={} mode=AGGRESSIVE_LIMIT",
                    resp.getPositionId(), resp.getUnderlyingSymbol(), side);

            boolean ok = fastCloseExecutor.close(resp, DefensiveExecutionMode.AGGRESSIVE_LIMIT, decision, ctx);
            if (ok) {
                submittedSymbols.add(resp.getUnderlyingSymbol());
                submittedIds.add(resp.getPositionId());

                // Stamp for ML and persist to the monitor timeline
                resp.setExitTrigger(IronCondorMonitorResponse.ExitTrigger.EMERGENCY);
                boolean closePut  = (side == CloseSide.PUT  || side == CloseSide.ALL) && resp.isHasPutSpread();
                boolean closeCall = (side == CloseSide.CALL || side == CloseSide.ALL) && resp.isHasCallSpread();
                if (closePut)  resp.setSpreadDecisionPut("CLOSE");
                if (closeCall) resp.setSpreadDecisionCall("CLOSE");

                IronCondorMonitorResponse saved = monitorRepo.save(resp);
                if (saved.getId() != null) {
                    savedRowIds.add(saved.getId());
                }
            } else {
                log.error("EMERGENCY CLOSE order failed for posId={} symbol={}",
                        resp.getPositionId(), resp.getUnderlyingSymbol());
            }
        }

        if (!submittedIds.isEmpty()) {
            scheduleEscalation(side, submittedIds, savedRowIds);
        }

        log.warn("EMERGENCY CLOSE summary: {} orders submitted side={} symbols={}",
                submittedSymbols.size(), side, submittedSymbols);

        return new EmergencyCloseResult(submittedSymbols.size(), submittedSymbols);
    }

    /**
     * Schedules a one-shot MARKET escalation.
     * Skipped entirely in paper mode.
     * If an escalation is already pending, the existing one covers the full set.
     */
    private void scheduleEscalation(CloseSide side, List<Integer> originalIds, List<Long> savedRowIds) {
        if (sessionBean.isPaperMoney()) {
            log.info("EMERGENCY CLOSE escalation skipped — paper mode");
            return;
        }

        if (!escalationPending.compareAndSet(false, true)) {
            log.warn("EMERGENCY CLOSE escalation already pending — not scheduling another");
            return;
        }

        scheduler.schedule(() -> {
            LocalTime etNow = ZonedDateTime.now(ET).toLocalTime();
            if (etNow.isAfter(MARKET_END)) {
                log.warn("EMERGENCY CLOSE escalation skipped — market closed (ET={})", etNow);
                escalationPending.set(false);
                return;
            }

            log.warn("EMERGENCY CLOSE ESCALATION: MARKET mode for {} original positions", originalIds.size());
            int escalated = 0;
            try {
                List<IronCondorMonitorResponse> current = analyzeTastyPositions.processPositions(true, AccountContext.from(sessionBean));
                for (IronCondorMonitorResponse resp : current) {
                    if (!originalIds.contains(resp.getPositionId())) {
                        continue;
                    }
                    CondorDefenseDecision decision = decisionForSide(side, resp);
                    if (decision == null) {
                        continue; // already closed
                    }
                    log.warn("EMERGENCY CLOSE ESCALATION MARKET posId={} symbol={}",
                            resp.getPositionId(), resp.getUnderlyingSymbol());
                    fastCloseExecutor.close(resp, DefensiveExecutionMode.MARKET, decision, AccountContext.from(sessionBean));
                    escalated++;
                }

                // Mark escalation on the originally-persisted rows
                if (escalated > 0) {
                    for (Long rowId : savedRowIds) {
                        monitorRepo.findById(rowId).ifPresent(r -> {
                            r.setEmergencyMarketEscalated(true);
                            monitorRepo.save(r);
                        });
                    }
                }

                log.warn("EMERGENCY CLOSE ESCALATION complete: {} MARKET orders submitted", escalated);
            } catch (Exception e) {
                log.error("EMERGENCY CLOSE ESCALATION failed", e);
            } finally {
                escalationPending.set(false);
            }
        }, escalationSeconds, TimeUnit.SECONDS);

        log.warn("EMERGENCY CLOSE ESCALATION scheduled in {} seconds", escalationSeconds);
    }

    private CondorDefenseDecision decisionForSide(CloseSide side, IronCondorMonitorResponse resp) {
        boolean hasPut  = resp.isHasPutSpread();
        boolean hasCall = resp.isHasCallSpread();
        return switch (side) {
            case PUT  -> hasPut  ? CondorDefenseDecision.CLOSE_PUT  : null;
            case CALL -> hasCall ? CondorDefenseDecision.CLOSE_CALL : null;
            case ALL  -> {
                if (hasPut && hasCall) yield CondorDefenseDecision.CLOSE_BOTH;
                if (hasPut)           yield CondorDefenseDecision.CLOSE_PUT;
                if (hasCall)          yield CondorDefenseDecision.CLOSE_CALL;
                yield null;
            }
        };
    }
}
