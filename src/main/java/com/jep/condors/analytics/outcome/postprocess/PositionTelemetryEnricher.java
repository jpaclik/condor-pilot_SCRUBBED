package com.jep.condors.analytics.outcome.postprocess;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.ExitReason;
import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.gex.defence.EdgeLossSeverity;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class PositionTelemetryEnricher {

    private final IronCondorMonitorResponseRepository monitorRepo;

    public void enrich(PositionOutcomeEntity o) {

        List<IronCondorMonitorResponse> rows =
            monitorRepo.findByPositionIdOrderByCapturedAtAsc(o.getPositionId());

        if (rows.isEmpty()) {
            return;
        }

        enrichEdgeLoss(o, rows);
        enrichEdgeLossTiming(o, rows);

        enrichRiskExtremes(o, rows);
        enrichRiskPersistence(o, rows);

        enrichDecisionStability(o, rows);
        enrichExecutionMismatch(o, rows);

        enrichRollExhaustion(o, rows);
    }

    private void enrichEdgeLoss(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        rows.stream()
            .filter(r -> Boolean.TRUE.equals(r.getEdgeLost()))
            .findFirst()
            .ifPresent(r -> {
                o.setEdgeLost(true);
                o.setEdgeLossSeverity(r.getEdgeLossSeverity());
                o.setEdgeLossReason(r.getEdgeLossReason());
            });
    }

    private void enrichRiskExtremes(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        double maxDelta =
            rows.stream()
                .mapToDouble(r ->
                    Math.max(
                        Math.abs(r.getDeltaPut()),
                        Math.abs(r.getDeltaCall())
                    )
                )
                .max()
                .orElse(0.0);

        o.setMaxDeltaBreach(maxDelta);

        double maxGamma =
            rows.stream()
                .mapToDouble(r ->
                    Math.max(
                        Math.abs(r.getGammaPut()),
                        Math.abs(r.getGammaCall())
                    )
                )
                .max()
                .orElse(0.0);

        o.setMaxGammaExposure(maxGamma);
    }

    private void enrichRollExhaustion(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        long rollRecommendations =
            rows.stream()
                .filter(r ->
                    "ROLL".equals(r.getSpreadDecisionPut()) ||
                    "ROLL".equals(r.getSpreadDecisionCall())
                )
                .count();

        // keep your current heuristic, but now it is behavior-aware
        o.setRollExhausted(
            rollRecommendations >= 3 && o.getRollCount() >= 3
        );
    }
    
    private void enrichRiskPersistence(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        Instant entry = o.getEntryTimestamp();

        int warnMinutes = 0;
        int dangerMinutes = 0;

        Instant firstWarn = null;
        Instant firstDanger = null;

        for (int i = 1; i < rows.size(); i++) {
            IronCondorMonitorResponse prev = rows.get(i - 1);
            IronCondorMonitorResponse curr = rows.get(i);

            long minutes =
                ChronoUnit.MINUTES.between(
                    prev.getCapturedAt(),
                    curr.getCapturedAt()
                );

            if (prev.getOverallRisk().ordinal() >= RiskLevel.WARN.ordinal()) {
                warnMinutes += minutes;
                if (firstWarn == null) {
                    firstWarn = prev.getCapturedAt();
                }
            }

            if (prev.getOverallRisk() == RiskLevel.DANGER) {
                dangerMinutes += minutes;
                if (firstDanger == null) {
                    firstDanger = prev.getCapturedAt();
                }
            }
        }

        o.setMinutesInWarn(warnMinutes);
        o.setMinutesInDanger(dangerMinutes);

        if (firstWarn != null) {
            long mins = ChronoUnit.MINUTES.between(entry, firstWarn);
            o.setFirstWarnMinutes((int) Math.max(0, mins));
        }
        if (o.getFirstWarnMinutes() != null && o.getFirstWarnMinutes() < 0) {
            log.warn(
                "Negative firstWarnMinutes posId={} entry={} firstWarn={}",
                o.getPositionId(),
                entry,
                firstWarn
            );
        }

        if (firstDanger != null) {
            long mins = ChronoUnit.MINUTES.between(entry, firstDanger);
            o.setFirstDangerMinutes((int) Math.max(0, mins));
        }
    }

    private void enrichEdgeLossTiming(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        Instant entry = o.getEntryTimestamp();

        rows.stream()
            .filter(r -> Boolean.TRUE.equals(r.getEdgeLost()))
            .findFirst()
            .ifPresent(r ->
                o.setMinutesToEdgeLoss(
                    (int) ChronoUnit.MINUTES.between(entry, r.getCapturedAt())
                )
            );

        EdgeLossSeverity worst =
            rows.stream()
                .map(IronCondorMonitorResponse::getEdgeLossSeverity)
                .filter(Objects::nonNull)
                .max(Enum::compareTo)
                .orElse(null);

        o.setMaxEdgeLossSeverity(worst);
    }

    private void enrichDecisionStability(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        int flips = 0;
        String last = null;

        for (IronCondorMonitorResponse r : rows) {
            String decision =
                r.getSpreadDecisionPut() + "|" + r.getSpreadDecisionCall();

            if (last != null && !decision.equals(last)) {
                flips++;
            }
            last = decision;
        }

        o.setDecisionFlipCount(flips);
    }

    private void enrichExecutionMismatch(
            PositionOutcomeEntity o,
            List<IronCondorMonitorResponse> rows) {

        boolean recommended =
            rows.stream().anyMatch(r ->
                "ROLL".equals(r.getSpreadDecisionPut()) ||
                "ROLL".equals(r.getSpreadDecisionCall()) ||
                "CLOSE".equals(r.getSpreadDecisionPut()) ||
                "CLOSE".equals(r.getSpreadDecisionCall())
            );

        boolean executed =
            o.getRollCount() > 0 ||
            Boolean.TRUE.equals(o.getEdgeLost()) ||
            o.getExitReason() != ExitReason.EXPIRED_WORTHLESS;

        o.setActionRecommendedButNotExecuted(recommended && !executed);
    }

}

