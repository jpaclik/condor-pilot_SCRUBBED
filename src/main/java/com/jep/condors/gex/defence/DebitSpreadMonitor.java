package com.jep.condors.gex.defence;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Authoritative decision engine for open DEBIT vertical positions — the directional
 * counterpart to {@link IronCondorMonitor}. The credit monitor is untouched; all debit
 * defense logic lives here, delegating the inverted P&L / exit math to
 * {@link DebitSpreadEvaluator} and tracking the stalled-duration timer (the primary debit
 * failure mode: a move that does not arrive fast enough).
 *
 * The {@link #evaluate} method is the pure, unit-tested decision core. Wiring it to live
 * position data (entry debit from OrderTxsContainer, current marks, entry spot / sold strike
 * from entry_candidate_snapshot, and the scheduling loops) is the remaining INTEGRATION SEAM,
 * activated only when BuildSpreadKnobs.DEBIT_MODE_ENABLED goes live on paper accounts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DebitSpreadMonitor {

    private final DebitSpreadEvaluator evaluator;

    /** Per-position directional-progress high-water mark and the time it was last improved. */
    private record ProgressMark(double best, Instant lastImprovement) {}

    private final ConcurrentMap<Long, ProgressMark> progressByPosition = new ConcurrentHashMap<>();

    public record DebitMonitorResult(
            DebitSpreadEvaluator.Decision decision,
            double profitDollars,
            double profitPct,
            double directionalProgress,
            long stalledMinutes
    ) {}

    /**
     * Evaluate one debit position. Updates the stall timer (resetting it whenever directional
     * progress improves by at least {@code minProgressDelta}) and returns the exit decision plus
     * computed P&L and progress telemetry.
     *
     * @param positionId              position key for stall-timer state
     * @param isCall                  true = call debit (bull call), false = put debit (bear put)
     * @param entryDebitPerContract   debit paid per contract (price units, positive)
     * @param markPerContract         current spread mark per contract
     * @param contracts               contract count
     * @param entrySpot               underlying price at entry
     * @param currentSpot             current underlying price
     * @param soldStrike              the sold (target) strike
     * @param dte                     days to expiration
     * @param now                     evaluation timestamp (injected for testability)
     * @param stalledThresholdMinutes stall window before CLOSE_STALLED fires
     * @param minProgressDelta        minimum progress increase counted as "improvement"
     */
    public DebitMonitorResult evaluate(
            long positionId,
            boolean isCall,
            double entryDebitPerContract,
            double markPerContract,
            int contracts,
            double entrySpot,
            double currentSpot,
            double soldStrike,
            int dte,
            Instant now,
            long stalledThresholdMinutes,
            double minProgressDelta
    ) {
        double progress = evaluator.directionalProgress(entrySpot, currentSpot, soldStrike, isCall);

        ProgressMark prior = progressByPosition.get(positionId);
        ProgressMark current;
        if (prior == null || progress >= prior.best() + minProgressDelta) {
            current = new ProgressMark(progress, now); // first sample or genuine improvement
        } else {
            current = new ProgressMark(prior.best(), prior.lastImprovement());
        }
        progressByPosition.put(positionId, current);

        long stalledMinutes = Math.max(0, Duration.between(current.lastImprovement(), now).toMinutes());

        double profitDollars = evaluator.profitDollars(entryDebitPerContract, markPerContract, contracts);
        double profitPct = evaluator.profitPct(entryDebitPerContract, markPerContract);

        DebitSpreadEvaluator.Decision decision = evaluator.decide(
                markPerContract, entryDebitPerContract, currentSpot, soldStrike, isCall,
                dte, stalledMinutes, stalledThresholdMinutes);

        if (decision != DebitSpreadEvaluator.Decision.HOLD) {
            log.info("DEBIT_MONITOR posId={} decision={} pnl$={} pnl%={} progress={} stalledMin={}",
                    positionId, decision,
                    String.format("%.2f", profitDollars),
                    String.format("%.1f", profitPct),
                    String.format("%.2f", progress),
                    stalledMinutes);
        }
        return new DebitMonitorResult(decision, profitDollars, profitPct, progress, stalledMinutes);
    }

    /** Clears stall-timer state for a closed/retired position. */
    public void forget(long positionId) {
        progressByPosition.remove(positionId);
    }
}
