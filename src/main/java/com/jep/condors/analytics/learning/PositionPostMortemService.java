package com.jep.condors.analytics.learning;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.outcome.ExitReason;
import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.analytics.outcome.PositionOutcomeRepository;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotRepository;
import com.jep.condors.gex.data.GexProfileRowEntity;
import com.jep.condors.gex.data.GexProfileSnapshotEntity;
import com.jep.condors.gex.data.GexProfileSnapshotRepository;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PositionPostMortemService {

    private final PositionOutcomeRepository outcomeRepo;
    private final PositionTechSnapshotRepository techRepo;
    private final PositionGexSnapshotRepository gexRepo;
    private final IronCondorMonitorResponseRepository monitorRepo;
    private final GexProfileSnapshotRepository gexProfileRepo;
    private final PositionLearningRecordRepository learningRepo;

    @Value("${condors.systemVersion:dev}")
    private String systemVersion;

    @Value("${condors.scoringModelVersion:unknown}")
    private String scoringModelVersion;

    /* ============================================================
     * Public entry
     * ============================================================ */

    @Transactional
    public PositionLearningRecord extractAndPersist(long positionId) {

        Optional<PositionLearningRecord> existing = learningRepo.findById(positionId);

        if (existing.isPresent()) {
            return existing.get();
        }

		PositionOutcomeEntity outcome = outcomeRepo.findById(positionId).orElseThrow();

		PositionTechSnapshotEntity tech = techRepo.findById(positionId).orElseThrow();

		PositionGexSnapshotEntity gex = gexRepo.findById(positionId).orElseThrow();

		List<IronCondorMonitorResponse> timeline = monitorRepo.findByPositionIdOrderByCapturedAtAsc(positionId);

		List<GexProfileSnapshotEntity> gexSnapshots = loadRelevantGexProfiles(outcome);

		GexLifecycleStats gexStats = analyzeGexLifecycle(gexSnapshots);

		PositionLearningRecord record = buildLearningRecord(outcome, tech, gex, timeline, gexStats);

        learningRepo.save(record);
        return record;
    }

    /* ============================================================
     * Build learning record
     * ============================================================ */

    private PositionLearningRecord buildLearningRecord(
            PositionOutcomeEntity outcome,
            PositionTechSnapshotEntity tech,
            PositionGexSnapshotEntity gex,
            List<IronCondorMonitorResponse> timeline,
            GexLifecycleStats gexStats
    ) {

        TimelineStats stats =
                computeTimelineStats(
                        timeline,
                        outcome.getInitialCredit(),
                        outcome.getRealizedPlDollars());

        FirstDefense firstDefense =
                findFirstDefense(timeline);

        Regret regret =
                computeRegret(outcome, timeline, firstDefense, stats);

        int width = (int) Math.round(outcome.getSpreadWidth());

        PositionLearningRecord.PositionLearningRecordBuilder b = PositionLearningRecord.builder();

        b.positionId(outcome.getPositionId());
        b.userId(outcome.getUserId());
        b.symbol(outcome.getUnderlyingSymbol());

        b.dteAtOpen(outcome.getEntryDte());
        b.daysHeld(outcome.getTimeInTradeMinutes() / 1440);

        b.putWidth(width);
        b.callWidth(width);

        b.netCredit(outcome.getInitialCredit());
        b.maxLoss(outcome.getMaxRisk());
        b.rewardRiskRatio(outcome.getInitialCredit() / outcome.getMaxRisk());

        b.shortPutDeltaAtOpen(nullSafe(outcome.getShortPutDelta()));
        b.shortCallDeltaAtOpen(nullSafe(outcome.getShortCallDelta()));

        b.smaRegimeAtOpen(tech.getSmaRegime());
        b.rsiBucketAtOpen(tech.getRsiBucket());
        b.ivrBucketAtOpen(tech.getIvrBucket());
        b.atrPercentileBucket(tech.getAtrPercentileBucket());
        
        if (tech.getUnderlyingPrice() != null
                && tech.getSma200() != null) {

            b.priceVsSma200(
                tech.getUnderlyingPrice() > tech.getSma200()
                    ? "ABOVE"
                    : "BELOW");
        }

        if (tech.getSma30() != null && tech.getSma200() != null) {

            b.sma30VsSma200(
                tech.getSma30() > tech.getSma200()
                    ? "BULLISH"
                    : "BEARISH");
        }
        
        b.gexRegimeAtOpen(gex.getGexBias());
        b.gexRegimeSticky(false);

        b.dominantPutWallDist(bucketDistance(outcome.getDistanceToPutWall()));
        b.dominantCallWallDist(bucketDistance(outcome.getDistanceToCallWall()));

        b.putWallStrength(gexStats.putWallStrength);
        b.callWallStrength(gexStats.callWallStrength);
        b.gexClusterCount(gexStats.maxClusterCount);
        b.gexRegimeFlipped(gexStats.regimeFlipped);
        b.breachedPutWall(gexStats.breachedPutWall);
        b.breachedCallWall(gexStats.breachedCallWall);

        b.touchedPutSide(stats.touchedPutSide);
        b.touchedCallSide(stats.touchedCallSide);

        b.deltaExceededThreshold(stats.deltaExceededThreshold);
        b.maxDrawdownPct(stats.maxDrawdownPct);

        b.rollCountTotal(outcome.getRollCount());
        b.rollCountPut(stats.rollEventsPut);
        b.rollCountCall(stats.rollEventsCall);

        b.firstDefenseType(firstDefense.firstDefenseType);
        b.firstDefenseTrigger(firstDefense.firstDefenseTrigger);
        b.firstDefenseDte(firstDefense.firstDefenseDte);

        b.closedEarly(outcome.getExitReason() != ExitReason.EXPIRED_WORTHLESS);
        b.outcomeType(outcome.getExitReason().name());

        b.pnlAbs(outcome.getRealizedPlDollars());
        b.pnlPctOfCredit(
                pctOfCredit(
                        outcome.getRealizedPlDollars(),
                        outcome.getInitialCredit()));

        b.profitTargetHit(outcome.getExitReason() == ExitReason.PROFIT_TARGET);
        b.maxLossHit(
                outcome.getRealizedPlDollars() <= -0.95 * outcome.getMaxRisk());

        b.shouldHaveRolledEarlier(regret.shouldHaveRolledEarlier);
        b.heldTooLong(regret.heldTooLong);
        b.rolledTooEarly(false);

        b.regretScore(regret.regretScore);

        b.systemVersion(systemVersion);
        b.scoringModelVersion(scoringModelVersion);

        return b.build();
    }

    /* ============================================================
     * GEX lifecycle
     * ============================================================ */

    private GexLifecycleStats analyzeGexLifecycle(
            List<GexProfileSnapshotEntity> snapshots
    ) {

        GexLifecycleStats s = new GexLifecycleStats();

        for (GexProfileSnapshotEntity snap : snapshots) {

            int clusters = 0;

            for (GexProfileRowEntity row : snap.getRows()) {

                if (row.getGexSigned() == null) {
                    continue;
                }

                double g = Math.abs(row.getGexSigned());

                if (g > 50_000) {
                    clusters++;
                }

                if ("PUT".equals(row.getSide())) {
                    s.maxPutWallGex = Math.max(s.maxPutWallGex, g);
                    if (snap.getMaxPutStrike() != null
                            && snap.getCurrentPrice() < snap.getMaxPutStrike()) {
                        s.breachedPutWall = true;
                    }
                }

                if ("CALL".equals(row.getSide())) {
                    s.maxCallWallGex = Math.max(s.maxCallWallGex, g);
                    if (snap.getMinCallStrike() != null
                            && snap.getCurrentPrice() > snap.getMinCallStrike()) {
                        s.breachedCallWall = true;
                    }
                }
            }

            s.maxClusterCount = Math.max(s.maxClusterCount, clusters);
        }

        s.putWallStrength = bucketWallStrength(s.maxPutWallGex);
        s.callWallStrength = bucketWallStrength(s.maxCallWallGex);

        return s;
    }

    /* ============================================================
     * Timeline analysis
     * ============================================================ */

    private TimelineStats computeTimelineStats(
            List<IronCondorMonitorResponse> timeline,
            double openingCredit,
            double realizedPnl
    ) {

        TimelineStats s = new TimelineStats();

        if (timeline == null || timeline.isEmpty()) {
            return s;
        }

        double peak = Double.NEGATIVE_INFINITY;
        double trough = Double.POSITIVE_INFINITY;
        double maxAbsDelta = 0.0;

        String prevPut = null;
        String prevCall = null;

        for (IronCondorMonitorResponse r : timeline) {

            if (r.getOtmPercentPut() <= 0.0) {
                s.touchedPutSide = true;
            }
            if (r.getOtmPercentCall() <= 0.0) {
                s.touchedCallSide = true;
            }

            maxAbsDelta =
                    Math.max(maxAbsDelta, Math.abs(r.getDeltaPut()));
            maxAbsDelta =
                    Math.max(maxAbsDelta, Math.abs(r.getDeltaCall()));

            peak = Math.max(peak, r.getCurrentProfitDollars());
            trough = Math.min(trough, r.getCurrentProfitDollars());

            if (isRollDecision(r.getSpreadDecisionPut())
                    && !isRollDecision(prevPut)) {
                s.rollEventsPut++;
            }

            if (isRollDecision(r.getSpreadDecisionCall())
                    && !isRollDecision(prevCall)) {
                s.rollEventsCall++;
            }

            prevPut = r.getSpreadDecisionPut();
            prevCall = r.getSpreadDecisionCall();
        }

        s.deltaExceededThreshold = maxAbsDelta >= 0.30;

        if (openingCredit != 0.0) {
            s.maxDrawdownPct =
                    (peak - trough) / Math.abs(openingCredit);
        }

        return s;
    }

    private FirstDefense findFirstDefense(
            List<IronCondorMonitorResponse> timeline
    ) {

        FirstDefense fd = new FirstDefense();

        for (IronCondorMonitorResponse r : timeline) {

            if (isActionableDecision(r.getSpreadDecisionPut())
                    || isActionableDecision(r.getSpreadDecisionCall())) {

                fd.firstDefenseAt = r.getCapturedAt();
                fd.firstDefenseDte = r.getDte();
                fd.firstDefenseTrigger =
                        r.getOverallRisk() != null
                                ? r.getOverallRisk().name()
                                : "UNKNOWN";

                fd.firstDefenseType =
                        isActionableDecision(r.getSpreadDecisionPut())
                                && isActionableDecision(r.getSpreadDecisionCall())
                                ? "BOTH"
                                : isActionableDecision(r.getSpreadDecisionPut())
                                        ? "PUT"
                                        : "CALL";
                break;
            }
        }
        return fd;
    }

    private Regret computeRegret(
            PositionOutcomeEntity outcome,
            List<IronCondorMonitorResponse> timeline,
            FirstDefense firstDefense,
            TimelineStats stats
    ) {

        Regret r = new Regret();

        Instant firstDeltaBreach = null;

        for (IronCondorMonitorResponse resp : timeline) {
            if (Math.abs(resp.getDeltaPut()) >= 0.30
                    || Math.abs(resp.getDeltaCall()) >= 0.30) {
                firstDeltaBreach = resp.getCapturedAt();
                break;
            }
        }

        if (firstDeltaBreach != null
                && firstDefense.firstDefenseAt != null
                && Duration.between(
                        firstDeltaBreach,
                        firstDefense.firstDefenseAt).toMinutes() > 60) {
            r.shouldHaveRolledEarlier = true;
        }

        if (outcome.getExitReason() == ExitReason.STOP_LOSS
                && stats.deltaExceededThreshold) {
            r.heldTooLong = true;
        }

        int score = 0;
        if (r.heldTooLong) {
            score += 40;
        }
        if (r.shouldHaveRolledEarlier) {
            score += 30;
        }
        if (stats.deltaExceededThreshold) {
            score += 20;
        }

        r.regretScore = Math.min(100, score);
        return r;
    }

    /* ============================================================
     * Helpers
     * ============================================================ */

    private static boolean isActionableDecision(String d) {
        if (d == null) {
            return false;
        }
        return !d.equalsIgnoreCase("HOLD")
                && !d.equalsIgnoreCase("N/A");
    }

    private static boolean isRollDecision(String d) {
        return d != null && d.startsWith("ROLL");
    }

    private static double nullSafe(Double d) {
        return d == null ? 0.0 : d;
    }

    private static double pctOfCredit(double pnl, double credit) {
        return credit == 0 ? 0.0 : pnl / credit;
    }

    private static String bucketDistance(Double d) {
        if (d == null) {
            return "UNKNOWN";
        }
        if (d <= 0.5) {
            return "NEAR";
        }
        if (d <= 1.5) {
            return "MID";
        }
        return "FAR";
    }

    private static String bucketWallStrength(double gex) {
        if (gex < 25_000) {
            return "WEAK";
        }
        if (gex < 100_000) {
            return "MEDIUM";
        }
        return "STRONG";
    }

    private List<GexProfileSnapshotEntity> loadRelevantGexProfiles(
            PositionOutcomeEntity outcome
    ) {

        List<GexProfileSnapshotEntity> all =
                gexProfileRepo.findBySymbolOrderByCapturedAtAsc(
                        outcome.getUnderlyingSymbol());

        List<GexProfileSnapshotEntity> filtered = new ArrayList<>();

        for (GexProfileSnapshotEntity s : all) {
            if (!s.getCapturedAt().isBefore(outcome.getEntryTimestamp())
                    && !s.getCapturedAt().isAfter(outcome.getExitTimestamp())) {
                filtered.add(s);
            }
        }
        return filtered;
    }

    /* ============================================================
     * Internal structs
     * ============================================================ */

    private static class TimelineStats {
        private boolean touchedPutSide;
        private boolean touchedCallSide;
        private boolean deltaExceededThreshold;
        private double maxDrawdownPct;
        private int rollEventsPut;
        private int rollEventsCall;
    }

    private static class FirstDefense {
        private Instant firstDefenseAt;
        private String firstDefenseType;
        private String firstDefenseTrigger;
        private int firstDefenseDte;
    }

    private static class Regret {
        private boolean shouldHaveRolledEarlier;
        private boolean heldTooLong;
        private int regretScore;
    }

    private static class GexLifecycleStats {
        private int maxClusterCount;
        private boolean breachedPutWall;
        private boolean breachedCallWall;
        private double maxPutWallGex;
        private double maxCallWallGex;
        private String putWallStrength = "UNKNOWN";
        private String callWallStrength = "UNKNOWN";
        private boolean regimeFlipped;
    }
}
