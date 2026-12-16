package com.jep.condors.analytics.outcome;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.learning.PositionLearningRecord;
import com.jep.condors.analytics.learning.PositionLearningRecordBuilderService;
import com.jep.condors.analytics.learning.PositionLearningRecordRepository;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotRepository;
import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.gex.data.GexBias;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.ExitTrigger;
import com.jep.condors.gex.defence.IronCondorMonitorResponseRepository;
import com.jep.condors.versioning.CondorLogicVersions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PositionOutcomeRecorder {

    private static final ZoneId MARKET_TZ = ZoneId.of("America/New_York");

    private final Set<Long> noSnapshotWarned = ConcurrentHashMap.newKeySet();

    private final PositionOutcomeRepository outcomeRepository;
    private final PositionGexSnapshotRepository gexRepo;
    private final PositionTechSnapshotRepository techRepo;
    private final EntryCandidateSnapshotRepository entryRepo;
    private final IronCondorMonitorResponseRepository monitorRepo;

    private final PositionLearningRecordBuilderService learningBuilder;
    private final PositionLearningRecordRepository learningRepo;

    @Transactional
    public void recordClosedPosition(OrderTxsContainer container) {

        if (container == null) return;

        long positionId = container.getPositionId();

        if (outcomeRepository.existsById(positionId)) return;
        if (noSnapshotWarned.contains(positionId)) return;

        try {

            var entryOpt = entryRepo.findFirstByPositionIdOrderByIdDesc(positionId);
            if (entryOpt.isEmpty()) {
                noSnapshotWarned.add(positionId);
                log.warn("Skipping outcome for posId={} sym={} — no entry snapshot (position opened outside search flow)",
                        positionId, container.getSymbol());
                return;
            }

            EntryCandidateSnapshotEntity entry = entryOpt.get();

            PositionGexSnapshotEntity gex =
                    gexRepo.findById(positionId)
                            .orElseThrow(() ->
                                    new IllegalStateException("Missing GEX snapshot " + positionId));

            PositionTechSnapshotEntity tech =
                    techRepo.findById(positionId)
                            .orElseThrow(() ->
                                    new IllegalStateException("Missing TECH snapshot " + positionId));

            IronCondorMonitorResponse monitor =
                    monitorRepo.findTopByPositionIdAndExitTriggerOrderByCapturedAtDesc(
                            positionId, IronCondorMonitorResponse.ExitTrigger.EMERGENCY)
                    .orElseGet(() -> monitorRepo.findTopByPositionIdOrderByCapturedAtDesc(positionId));

            Instant entryTs = deriveEntryTimestamp(container);
            Instant exitTs = deriveExitTimestamp(container);

            PositionOutcomeEntity e = new PositionOutcomeEntity();

            /* identity */

            e.setPositionId(positionId);
            e.setUserId(container.getUserId());
            e.setUnderlyingSymbol(container.getSymbol());

            e.setStrategyType(
                    fromEntrySpreads(
                            tech.getShortPutDelta(),
                            tech.getShortCallDelta()));

            boolean isDebit = entry.getPositionType() != null
                    && entry.getPositionType().endsWith("_DEBIT_VERTICAL");
            e.setPositionMode(isDebit
                    ? com.jep.condors.gex.open.PositionMode.DEBIT
                    : com.jep.condors.gex.open.PositionMode.CREDIT);

            /* entry characteristics */

            int contracts = deriveContracts(container);

            double openingCredit = container.getOpeningCredit();

            double maxRisk =
                    (entry.getSpreadWidth() * 100.0 * contracts)
                            - (openingCredit * 100.0);

            e.setEntryTimestamp(entryTs);
            e.setEntryDte(entry.getEntryDte());
            e.setSpreadWidth(entry.getSpreadWidth());
            e.setContracts(contracts);
            e.setInitialCredit(openingCredit);
            e.setMaxRisk(maxRisk);

            /* entry scores */

            e.setEconomicScore(entry.getEconomicScore());
            e.setStructureScore(entry.getStructureScore());
            e.setBlendedScore(entry.getBlendedScore());

            double compositeScore =
                    computeCompositeScore(entry, gex.getGexBias());

            e.setCompositeScore(compositeScore);

            /* GEX */

            e.setSignedTotalGex(gex.getSignedTotalGex());
            e.setGexBias(gex.getGexBias());
            e.setDistanceToPutWall(gex.getDistanceToPutWall());
            e.setDistanceToCallWall(gex.getDistanceToCallWall());
            e.setPutWallConfidence(gex.getPutWallConfidence());
            e.setCallWallConfidence(gex.getCallWallConfidence());
            e.setClusterCount(gex.getClusterCount());
            e.setRegimeSticky(gex.getRegimeSticky());

            /* technical */

            e.setSmaRegime(safeEnum(SmaRegime.class, tech.getSmaRegime(), SmaRegime.UNKNOWN));
            e.setRsiBucket(safeEnum(RsiBucket.class, tech.getRsiBucket(), RsiBucket.UNKNOWN));
            e.setIvrBucket(safeEnum(IvrBucket.class, tech.getIvrBucket(), IvrBucket.UNKNOWN));
            e.setAtrPercentileBucket(safeEnum(AtrPercentileBucket.class,
                    tech.getAtrPercentileBucket(), AtrPercentileBucket.UNKNOWN));
            e.setVixPercentileBucket(entry.getVixPercentileBucket());

            e.setShortPutDelta(tech.getShortPutDelta());
            e.setShortCallDelta(tech.getShortCallDelta());

            e.setEarningsWithinTrade(tech.isEarningsWithinTrade());
            e.setDividendWithinTrade(tech.isDividendWithinTrade());

            /* exit */

            e.setExitTimestamp(exitTs);

            int minutes =
                    (int) Duration.between(entryTs, exitTs).toMinutes();

            e.setTimeInTradeMinutes(minutes);

            double profitSpread = container.getTotalProfit();

            double profitDollars = profitSpread * 100.0;

            e.setRealizedPlDollars(profitDollars);

            double pct =
                    openingCredit != 0
                            ? profitSpread / openingCredit
                            : 0;

            e.setRealizedPlPercent(pct);

            e.setExitReason(
                    deriveExitReason(container, monitor));

            /* defense */

            e.setRollCount(container.getNumberRolls());

            applyEdgeLoss(e, monitor);

            applyProfitTargetTelemetry(e, monitor, openingCredit, profitSpread, contracts);

            /* versions */

            // logic_version = the version that produced THIS entry (immutable on the snapshot),
            // not the current build constant. The recorder runs at close, often long after entry.
            e.setLogicVersion(CondorLogicVersions.outcomeLogicVersion(entry.getLogicVersion()));
            e.setOutcomeVersion(CondorLogicVersions.OUTCOME_VERSION);
            e.setTradingWindow(entry.getTradingWindow());

            outcomeRepository.save(e);

            persistLearningRecord(e);

            log.info(
                    "Recorded PositionOutcome posId={} sym={} P/L=${}",
                    e.getPositionId(),
                    e.getUnderlyingSymbol(),
                    profitDollars
            );

        } catch (Exception ex) {

            log.error("Outcome recording failed posId={}", positionId, ex);

        }
    }

    /* --------------------------------------------------------- */

    private int deriveContracts(OrderTxsContainer container) {

        return container.getOrderTxTableRows().stream()
                .filter(r -> "OPEN".equalsIgnoreCase(r.getComment()))
                .mapToInt(r -> {
                    if (r.getTastyTxItems() == null || r.getTastyTxItems().isEmpty()) return 1;
                    var qty = r.getTastyTxItems().get(0).getQuantity();
                    return qty != null ? qty.intValue() : 1;
                })
                .sum();
    }

    /* --------------------------------------------------------- */

    private double computeCompositeScore(
            EntryCandidateSnapshotEntity entry,
            GexBias regime) {

        double eco = entry.getEconomicScore();
        double struct = entry.getStructureScore();
        double blend = entry.getBlendedScore();

        double containment =
                entry.getEntryContainmentScore() == null
                        ? 0
                        : entry.getEntryContainmentScore();

        double wall =
                entry.getEntryWallConfidenceSide() == null
                        ? 0
                        : entry.getEntryWallConfidenceSide();

        double wEco;
        double wStruct;
        double wBlend;

        switch (regime) {

            case NEUTRAL:
                wEco = 0.20;
                wStruct = 0.45;
                wBlend = 0.35;
                break;

            case BULLISH:
            case BEARISH:
                wEco = 0.40;
                wStruct = 0.25;
                wBlend = 0.35;
                break;

            default:
                wEco = 0.25;
                wStruct = 0.35;
                wBlend = 0.40;
        }

        double base =
                eco * wEco +
                struct * wStruct +
                blend * wBlend;

        double containmentBonus = containment * 0.25;
        double wallBonus = wall * 0.20;

        double composite =
                (base * 0.65)
                        + containmentBonus
                        + wallBonus;

        return clamp01(composite);
    }

    /* --------------------------------------------------------- */

    private ExitReason deriveExitReason(
            OrderTxsContainer c,
            IronCondorMonitorResponse resp) {

        if (resp != null && resp.isProfitTargetExecutionEscalated())
            return ExitReason.PROFIT_TARGET_EXECUTION_ESCALATED;

        if (resp != null && resp.getExitTrigger() == ExitTrigger.EMERGENCY)
            return ExitReason.EMERGENCY_CLOSE;

        if (resp != null && resp.getExitTrigger() == ExitTrigger.CAPITAL)
            return ExitReason.CAPITAL_EXIT;

        if (c.getTotalProfit() > 0) {
            if (resp != null && resp.getExitTrigger() == ExitTrigger.PROFIT_TARGET)
                return ExitReason.PROFIT_TARGET;
            // Defensive close can produce a profit (e.g. spread decayed but still threatening)
            if (resp != null && Boolean.TRUE.equals(resp.getEdgeLost()))
                return ExitReason.STOP_LOSS;
            // Only classify as EXPIRED_WORTHLESS when we can positively confirm the close date
            // matched the expiration date. Paper brokers often remove worthless positions without
            // generating a close transaction, so absence of evidence defaults to PROFIT_TARGET.
            return confirmedExpiredOnExpDate(c) ? ExitReason.EXPIRED_WORTHLESS : ExitReason.PROFIT_TARGET;
        }

        if (c.getTotalProfit() < 0)
            return ExitReason.STOP_LOSS;

        return ExitReason.SYSTEM_FORCED;
    }

    private static final DateTimeFormatter EXP_DATE_FMT =
            DateTimeFormatter.ofPattern("M/d/yy", Locale.US);

    private boolean confirmedExpiredOnExpDate(OrderTxsContainer c) {
        String expDatesCsv = c.getExpDates();
        if (expDatesCsv == null || expDatesCsv.isBlank()) return false;

        LocalDate earliestExp = null;
        for (String s : expDatesCsv.split(",")) {
            try {
                LocalDate d = LocalDate.parse(s.trim(), EXP_DATE_FMT);
                if (earliestExp == null || d.isBefore(earliestExp)) earliestExp = d;
            } catch (Exception ignored) {}
        }
        if (earliestExp == null) return false;

        LocalDate latestClose = c.getOrderTxTableRows().stream()
                .filter(r -> "close".equalsIgnoreCase(r.getComment()))
                .map(r -> {
                    try {
                        return LocalDateTime.parse(r.getTimestamp(), OrderTxTableRow.dateTimeFormatter)
                                .toLocalDate();
                    } catch (Exception e) {
                        return null;
                    }
                })
                .filter(d -> d != null)
                .max(Comparator.naturalOrder())
                .orElse(null);

        return latestClose != null && !latestClose.isBefore(earliestExp);
    }

    /* --------------------------------------------------------- */

    private void applyProfitTargetTelemetry(
            PositionOutcomeEntity e,
            IronCondorMonitorResponse monitor,
            double openingCredit,
            double profitSpread,
            int contracts) {

        if (monitor == null || monitor.getProfitTargetTriggeredAt() == null) return;

        e.setProfitTargetTriggeredAt(monitor.getProfitTargetTriggeredAt());

        Double midAtTrigger = monitor.getProfitTargetMidAtTrigger();
        if (midAtTrigger != null && contracts > 0) {
            // Actual cost to close per contract: opening credit minus realized P&L per contract
            double actualClosePerContract = openingCredit - (profitSpread / contracts);
            e.setFillMidDelta(actualClosePerContract - midAtTrigger);
        }
    }

    /* --------------------------------------------------------- */

    private void applyEdgeLoss(
            PositionOutcomeEntity e,
            IronCondorMonitorResponse r) {

        if (r == null) return;

        e.setEdgeLost(r.getEdgeLost());

        if (Boolean.TRUE.equals(r.getEdgeLost())) {
            e.setEdgeLossSeverity(r.getEdgeLossSeverity());
            e.setEdgeLossReason(r.getEdgeLossReason());
        }
    }

    /* --------------------------------------------------------- */

    private Instant deriveEntryTimestamp(OrderTxsContainer container) {

        return container.getOrderTxTableRows().stream()
                .min(Comparator.comparing(PositionOutcomeRecorder::parseRowTimestamp))
                .map(PositionOutcomeRecorder::parseRowTimestamp)
                .orElseThrow();
    }

    private Instant deriveExitTimestamp(OrderTxsContainer container) {

        return container.getOrderTxTableRows().stream()
                .max(Comparator.comparing(PositionOutcomeRecorder::parseRowTimestamp))
                .map(PositionOutcomeRecorder::parseRowTimestamp)
                .orElseThrow();
    }

    private static Instant parseRowTimestamp(OrderTxTableRow row) {

        LocalDateTime ldt = LocalDateTime.parse(
                row.getTimestamp(),
                OrderTxTableRow.dateTimeFormatter);

        return ldt.atZone(MARKET_TZ).toInstant();
    }
    
    private void persistLearningRecord(PositionOutcomeEntity outcome) {

        try {

            PositionLearningRecord record =
                    learningBuilder.build(outcome);

            record.setUserId(outcome.getUserId());
            learningRepo.save(record);

            log.info(
                "LearningRecord persisted posId={}",
                outcome.getPositionId()
            );

        } catch (Exception ex) {

            log.error(
                "Failed to build learning record for posId={}",
                outcome.getPositionId(),
                ex
            );
        }
    }

    private double clamp01(double v) {

        if (v < 0) return 0;
        if (v > 1) return 1;
        return v;
    }

    private static <T extends Enum<T>> T safeEnum(Class<T> cls, String value, T fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Enum.valueOf(cls, value);
        } catch (IllegalArgumentException e) {
            log.warn("Unknown {} value '{}' — recording as {}", cls.getSimpleName(), value, fallback);
            return fallback;
        }
    }

    public static StrategyType fromEntrySpreads(
            Double shortPutDelta,
            Double shortCallDelta) {

        boolean hasPut = shortPutDelta != null;
        boolean hasCall = shortCallDelta != null;

        if (hasPut && hasCall) return StrategyType.IRON_CONDOR;
        if (hasPut) return StrategyType.PUT_SPREAD;
        if (hasCall) return StrategyType.CALL_SPREAD;

        return StrategyType.UNKNOWN;
    }
}