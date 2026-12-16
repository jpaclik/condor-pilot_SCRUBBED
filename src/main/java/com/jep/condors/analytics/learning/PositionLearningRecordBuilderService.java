package com.jep.condors.analytics.learning;

import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.ExitReason;
import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PositionLearningRecordBuilderService {

    private final EntryCandidateSnapshotRepository entrySnapshotRepo;
    private final IronCondorMonitorResponseRepository monitorRepo;

    public PositionLearningRecord build(PositionOutcomeEntity outcome) {

        Long positionId = outcome.getPositionId();

        EntryCandidateSnapshotEntity entry =
                entrySnapshotRepo.findFirstByPositionIdOrderByIdDesc(positionId)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "No EntryCandidateSnapshotEntity for positionId=" + positionId
                                )
                        );

        int daysHeld = Math.max(
                1,
                outcome.getTimeInTradeMinutes() / (60 * 24)
        );

        double rewardRiskRatio =
                outcome.getMaxRisk() > 0.0
                        ? outcome.getInitialCredit() / outcome.getMaxRisk()
                        : 0.0;

        return PositionLearningRecord.builder()
                .positionId(positionId)
                .symbol(outcome.getUnderlyingSymbol())

                /* ======================
                 * Lifecycle
                 * ====================== */
                .dteAtOpen(outcome.getEntryDte())
                .dteAtClose(Math.max(0, outcome.getEntryDte() - daysHeld))
                .daysHeld(daysHeld)

                /* ======================
                 * Structure
                 * ====================== */
                .putWidth((int) outcome.getSpreadWidth())
                .callWidth((int) outcome.getSpreadWidth())
                .netCredit(outcome.getInitialCredit())
                .maxLoss(outcome.getMaxRisk())
                .rewardRiskRatio(rewardRiskRatio)
				.shortPutDeltaAtOpen(outcome.getShortPutDelta() != null ? outcome.getShortPutDelta() : 0.0)
				.shortCallDeltaAtOpen(outcome.getShortCallDelta() != null ? outcome.getShortCallDelta() : 0.0)
                
                /* ======================
                 * Tech at Entry
                 * ====================== */
                .smaRegimeAtOpen(outcome.getSmaRegime().name())
                .rsiBucketAtOpen(outcome.getRsiBucket().name())
                .ivrBucketAtOpen(outcome.getIvrBucket().name())
                .atrPercentileBucket(outcome.getAtrPercentileBucket().name())

                /* ======================
                 * GEX at Entry
                 * ====================== */
                .gexRegimeAtOpen(outcome.getGexBias())
                .gexRegimeSticky(entry.isGexRegimeSticky())
                .dominantPutWallDist(bucket(outcome.getDistanceToPutWall()))
                .dominantCallWallDist(bucket(outcome.getDistanceToCallWall()))
                .gexClusterCount(entry.getGexClusterCount())
                
                /* ======================
                 * Entry Scores
                 * ====================== */
                .economicScore(entry.getEconomicScore())
                .structureScore(entry.getStructureScore())
                .blendedScore(entry.getBlendedScore())

                /* ======================
                 * Path Flags (placeholder)
                 * ====================== */
                .breachedPutWall(false)
                .breachedCallWall(false)
                .gexRegimeFlipped(false)

                /* ======================
                 * Defense Summary
                 * ====================== */
                .rollCountTotal(outcome.getRollCount())
                .firstDefenseType(
                        deriveFirstDefenseType(positionId, outcome.getRollCount())
                )
                .firstDefenseTrigger(outcome.getExitReason().name())
                .firstDefenseDte(outcome.getEntryDte())
                .totalRollCredit(0.0)

                /* ======================
                 * Outcome
                 * ====================== */
                .outcomeType(mapOutcome(outcome))
                .pnlAbs(outcome.getRealizedPlDollars())
                .pnlPctOfCredit(outcome.getRealizedPlPercent())
                .maxLossHit(outcome.getExitReason() == ExitReason.MAX_LOSS_AVOIDANCE)
                .profitTargetHit(outcome.getExitReason() == ExitReason.PROFIT_TARGET)

                /* ======================
                 * Evaluation
                 * ====================== */
                .regretScore(RegretHeuristics.score(outcome))

                /* ======================
                 * Meta
                 * ====================== */
                .systemVersion(outcome.getLogicVersion())
                .scoringModelVersion("gex-ic-1")
                .tradingWindow(entry.getTradingWindow())

                .build();
    }

    /**
     * Scans the monitor timeline to determine what defense action type was first
     * recommended: ROLL, CLOSE, BOTH, or NONE (no defensive action ever recommended).
     */
    private String deriveFirstDefenseType(Long positionId, int rollCount) {
        List<IronCondorMonitorResponse> timeline =
                monitorRepo.findByPositionIdOrderByCapturedAtAsc(positionId);

        for (IronCondorMonitorResponse r : timeline) {
            boolean putAction = isDefensiveAction(r.getSpreadDecisionPut());
            boolean callAction = isDefensiveAction(r.getSpreadDecisionCall());

            if (putAction && callAction) return "BOTH";
            if (putAction)               return "PUT_" + actionType(r.getSpreadDecisionPut());
            if (callAction)              return "CALL_" + actionType(r.getSpreadDecisionCall());
        }

        // Fall back to roll count if no explicit decision found in timeline
        return rollCount > 0 ? "ROLL" : "NONE";
    }

    private static boolean isDefensiveAction(String decision) {
        if (decision == null) return false;
        String d = decision.toUpperCase();
        return d.startsWith("ROLL") || d.startsWith("CLOSE");
    }

    private static String actionType(String decision) {
        if (decision == null) return "NONE";
        return decision.toUpperCase().startsWith("ROLL") ? "ROLL" : "CLOSE";
    }

    private String mapOutcome(PositionOutcomeEntity o) {
        if (o.getRealizedPlDollars() > 0) {
            return "WIN";
        }
        if (o.getRealizedPlDollars() < 0) {
            return "LOSS";
        }
        return "BREAKEVEN";
    }

    private String bucket(Double distance) {
        if (distance == null) {
            return "UNKNOWN";
        }
        if (distance < 0.01) {
            return "NEAR";
        }
        if (distance < 0.03) {
            return "MID";
        }
        return "FAR";
    }
}
