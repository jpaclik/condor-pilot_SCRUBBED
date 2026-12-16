package com.jep.condors.analytics.outcome.postprocess;

import static com.jep.condors.data.ordertxs.LegSignatureUtil.sigFrom;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.outcome.ExitReason;
import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.analytics.outcome.PositionOutcomeRepository;
import com.jep.condors.data.ordertxs.LegSignatureUtil.LegSig;
import com.jep.condors.data.ordertxs.OrderTxTableRow;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.OrderTxsContainerRepository;
import com.jep.condors.versioning.CondorLogicVersions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class PositionOutcomePostProcessorImpl
        implements PositionOutcomePostProcessor {

    private static final ZoneId MARKET_TZ =
            ZoneId.of("America/New_York");

    private final PositionOutcomeRepository outcomeRepo;
    private final OrderTxsContainerRepository containerRepo;
    private final PositionTelemetryEnricher positionTelemetryEnricher;
    private final DefenseQualityScorer defenseQualityScorer;
   
    @Override
    @Transactional
    public void postProcess(long positionId) {

        PositionOutcomeEntity o =
                outcomeRepo.findById(positionId)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "No PositionOutcomeEntity for positionId=" + positionId
                                ));

        if (o.isPostProcessed()) {
            return;
        }
        
        log.debug("Post-processing position " + positionId);

        OrderTxsContainer container =
                containerRepo.findByPositionId((int) positionId)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "No OrderTxsContainer for positionId=" + positionId
                                ));

        List<OrderTxTableRow> rows = container.getOrderTxTableRows();

        if (rows == null || rows.isEmpty()) {
            log.warn("No OrderTxTableRow records for positionId={}", positionId );
            return;
        }
        
        Set<LegSig> openLegs = resolveOpenLegsAtEntry(rows);

        double putWidth  = computeWidth(openLegs, false);
        double callWidth = computeWidth(openLegs, true);

        o.setSpreadWidth(Math.max(putWidth, callWidth));

        // Real contract quantity. initial_credit is the TOTAL credit across contracts
        // (OrderTxTableRow.price javadoc), so max_risk must use the true quantity — not a
        // hard-coded 1, which understated max_risk (and inflated realized_pl_percent) for every
        // multi-contract position. 0 only when no opening legs resolved (degenerate row).
        o.setContracts(openLegs.isEmpty() ? 0 : Math.max(1, resolveOpenContracts(rows)));

        /* ======================================================
         * Derive entry / exit timestamps (timestamp-based)
         * ====================================================== */

        Instant entryTs =
                rows.stream()
                        .map(PositionOutcomePostProcessorImpl::parseTimestamp)
                        .filter(Objects::nonNull)
                        .min(Instant::compareTo)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Unable to derive entry timestamp for positionId=" + positionId
                                ));

        Instant exitTs =
                rows.stream()
                        .map(PositionOutcomePostProcessorImpl::parseTimestamp)
                        .filter(Objects::nonNull)
                        .max(Instant::compareTo)
                        .orElse(entryTs);

        o.setEntryTimestamp(entryTs);
        o.setExitTimestamp(exitTs);

        o.setTimeInTradeMinutes(
                (int) ChronoUnit.MINUTES.between(entryTs, exitTs)
        );

        /* ======================================================
         * Backfill placeholder numeric fields
         * ====================================================== */

        backfillEntryDte(o, container);
        backfillRiskMetrics(o);

        /* ======================================================
         * Telemetry-derived enrichment (NEW)
         * ====================================================== */

        positionTelemetryEnricher.enrich(o);
        
        /* ======================================================
         * Derived outcome flags
         * ====================================================== */

        deriveOutcomeFlags(o);

        /* ======================================================
         * Defense quality scoring
         * ====================================================== */

        DefenseQualityScorer.Result dq = defenseQualityScorer.score(o);
        o.setDefenseQualityScore(dq.score());
        o.setDefenseQualityBreakdown(dq.breakdown());
        
        /* ======================================================
         * Finalize
         * ====================================================== */

        // PRESERVE the entry-time logic_version the recorder copied from the snapshot. Reprocessing
        // must NOT restamp it with the current build constant (that was the cohort-contamination bug).
        o.setLogicVersion(CondorLogicVersions.outcomeLogicVersion(o.getLogicVersion()));
        o.setOutcomeVersion(CondorLogicVersions.OUTCOME_VERSION);
        o.setPostProcessed(true);
        o.setPostProcessedAt(Instant.now());

        outcomeRepo.save(o);

        log.info(
                "Post-processed PositionOutcome posId={} earlyExit={} defensiveExit={} rollExhausted={}",
                positionId,
                o.getEarlyExit(),
                o.getDefensiveExit(),
                o.getRollExhausted()
        );
    }

    @Override
    @Transactional
    public void postProcessAllUnprocessed(long userId) {

        // Also re-process any rows that were previously processed but have spread_width=0,
        // which indicates the processing ran when close orders cancelled out the entry legs.
        outcomeRepo.resetPostProcessedWhereZeroWidth(userId);

        List<Long> ids = outcomeRepo.findIdsByPostProcessedFalseAndUserId(userId);

        log.info(
                "Post-processing {} PositionOutcome rows",
                ids.size()
        );

        for (Long id : ids) {
            try {
                postProcess(id);
            } catch (Exception e) {
                log.error(
                        "Failed to post-process positionId={}",
                        id,
                        e
                );
            }
        }
    }

    /* ============================================================
     * Backfill helpers
     * ============================================================ */

    private void backfillEntryDte(
            PositionOutcomeEntity o,
            OrderTxsContainer container) {

        if (o.getEntryTimestamp() == null) {
            return;
        }

        // Re-resolve open legs (same logic as spread width)
        Set<LegSig> openLegs =
                resolveOpenLegsAtEntry(container.getOrderTxTableRows());

        if (openLegs.isEmpty()) {
            return;
        }

        // All legs share the same expiration → take any
        LegSig anyLeg = openLegs.iterator().next();

        LocalDate expiration =
                parseExpiration(anyLeg.exp);

        if (expiration == null) {
            log.warn(
                    "Unable to parse expiration for positionId={}",
                    o.getPositionId()
            );
            return;
        }

        LocalDate entryDate =
                o.getEntryTimestamp()
                        .atZone(MARKET_TZ)
                        .toLocalDate();

        long dte = ChronoUnit.DAYS.between(entryDate, expiration);

        o.setEntryDte((int) Math.max(0, dte));
    }

    static void backfillRiskMetrics(PositionOutcomeEntity o) {

        if (o.getSpreadWidth() <= 0.0 || o.getContracts() <= 0) {
            return;
        }

        double maxRisk = (o.getPositionMode() == com.jep.condors.gex.open.PositionMode.DEBIT)
                ? computeDebitMaxRisk(o.getInitialCredit())
                : computeMaxRisk(o.getSpreadWidth(), o.getContracts(), o.getInitialCredit());

        o.setMaxRisk(maxRisk);

        if (maxRisk != 0.0) {
            o.setRealizedPlPercent( o.getRealizedPlDollars() / maxRisk
            );
        }
    }

    /**
     * Defined-risk max loss in dollars: (width * 100 * contracts) - (totalCredit * 100).
     * initialCredit is the total spread credit across all contracts.
     */
    static double computeMaxRisk(double spreadWidth, int contracts, double initialCredit) {
        return (spreadWidth * 100.0 * contracts) - (initialCredit * 100.0);
    }

    /**
     * Long debit vertical max loss = the net debit paid. initialCredit is stored as the NEGATIVE
     * total opening debit (priceEffect=Debit), so the debit paid = -initialCredit. Independent of
     * spread width (unlike a defined-risk credit spread).
     */
    static double computeDebitMaxRisk(double initialCredit) {
        return -initialCredit * 100.0;
    }

    /**
     * Real contract quantity = the number of spreads = the per-leg quantity. Sums each distinct
     * opening leg's quantity across every OPEN-comment row (keyed by the OCC symbol) and takes the
     * max across legs. This handles both scaling across rows AND a single order that filled in
     * multiple clips (the same leg appears more than once, e.g. qty 2 + qty 1 = 3) — the original
     * recorder and a naive first-item-per-row read both undercount those. Falls back to 1 when an
     * OPEN row carries no resolvable opening legs (e.g. synthetic paper fills).
     */
    static int resolveOpenContracts(List<OrderTxTableRow> rows) {
        if (rows == null) {
            return 0;
        }
        java.util.Map<String, Integer> perLeg = new java.util.HashMap<>();
        boolean sawOpenRow = false;
        for (OrderTxTableRow r : rows) {
            if (!"OPEN".equalsIgnoreCase(r.getComment())) {
                continue;
            }
            sawOpenRow = true;
            if (r.getTastyTxItems() == null) {
                continue;
            }
            for (var t : r.getTastyTxItems()) {
                if (t == null || t.getAction() == null) continue;
                if (!t.getAction().toLowerCase().contains("to open")) continue;
                String leg = t.getSymbol() != null ? t.getSymbol() : ("leg#" + perLeg.size());
                int q = t.getQuantity() != null ? Math.abs(t.getQuantity().intValue()) : 0;
                perLeg.merge(leg, q, Integer::sum);
            }
        }
        if (perLeg.isEmpty()) {
            return sawOpenRow ? 1 : 0;
        }
        return perLeg.values().stream().mapToInt(Integer::intValue).max().orElse(1);
    }

    /* ============================================================
     * Derived flags
     * ============================================================ */

    private void deriveOutcomeFlags(PositionOutcomeEntity o) {

        /* Early exit: exited before ~35% of a 30D lifecycle */
        if (o.getTimeInTradeMinutes() > 0) {

            int approxThirtyDaysMinutes = 30 * 24 * 60;

            o.setEarlyExit(
                    o.getTimeInTradeMinutes()
                            < (int) (0.35 * approxThirtyDaysMinutes)
            );
        }

        /* Defensive exit */
        o.setDefensiveExit(
                o.getExitReason() == ExitReason.STOP_LOSS
                        || Boolean.TRUE.equals(o.getEdgeLost())
        );

        /* Roll exhaustion */
        o.setRollExhausted( o.getRollCount() >= 3);
    }

    /* ============================================================
     * Timestamp parsing
     * ============================================================ */

    private static Instant parseTimestamp(OrderTxTableRow row) {

        if (row == null || row.getTimestamp() == null) {
            return null;
        }

        LocalDateTime ldt =
                LocalDateTime.parse(
                        row.getTimestamp(),
                        OrderTxTableRow.dateTimeFormatter
                );

        return ldt.atZone(MARKET_TZ).toInstant();
    }
    
    private double computeWidth(Set<LegSig> legs, boolean calls) {

        List<Double> strikes =
            legs.stream()
                .filter(l -> l.isCall == calls)
                .map(l -> Double.parseDouble(l.strike))
                .sorted()
                .toList();

        if (strikes.size() < 2) {
            return 0.0;
        }

        return strikes.get(strikes.size() - 1) - strikes.get(0);
    }
    
    private Set<LegSig> resolveOpenLegsAtEntry(List<OrderTxTableRow> rows) {

        // Collect only the legs from the first (entry) order.
        // Processing close orders too would cancel out all legs for fully closed positions,
        // producing an empty set and spread_width=0.
        Set<LegSig> open = new java.util.HashSet<>();

        rows.stream()
            .sorted(java.util.Comparator.comparing(OrderTxTableRow::getOrderId))
            .forEach(r -> {
                if (r.getTastyTxItems() == null) {
                    return;
                }
                for (var t : r.getTastyTxItems()) {
                    if (t == null || t.getAction() == null) continue;
                    if (!t.getAction().toLowerCase().contains("to open")) continue;

                    LegSig sig = sigFrom(t);
                    if (sig == null) continue;

                    open.add(sig);
                }
            });

        return open;
    }
    
    private static LocalDate parseExpiration(String exp) {

        if (exp == null || exp.isBlank()) {
            return null;
        }

        // Expected: M/d/yy (e.g. "7/18/25")
        String[] parts = exp.split("/");
        if (parts.length != 3) {
            return null;
        }

        int month = Integer.parseInt(parts[0]);
        int day   = Integer.parseInt(parts[1]);
        int year  = 2000 + Integer.parseInt(parts[2]);

        return LocalDate.of(year, month, day);
    }


}
