package com.jep.condors.data.ordertxs;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.outcome.PositionOutcomeRecorder;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionEntrySnapshotRecorder;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class EntryLinkReconciliationService {

    private final SymbolPositionsRepository symbolPositionsRepository;
    private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;
    private final PositionEntrySnapshotRecorder positionEntrySnapshotRecorder;
    private final PositionOutcomeRecorder positionOutcomeRecorder;

    /**
     * Reconcile missing EntryCandidateSnapshot ↔ Position links.
     *
     * Safe to run repeatedly.
     */
    @Transactional
    public void reconcile(AccountContext ctx) {

    	Iterable<SymbolPositions> allSymbols = symbolPositionsRepository.findByUserId(ctx.userId());

        int repaired = 0;

        for (SymbolPositions sp : allSymbols) {
            if (sp.getPositionContainers() == null) {
                continue;
            }

            for (OrderTxsContainer container : sp.getPositionContainers()) {

                Optional<OrderTxTableRow> openRowOpt = findOpenRow(container);
                if (openRowOpt.isEmpty()) {
                    continue;
                }

                long openOrderId = openRowOpt.get().getOrderId();
                long positionId  = container.getPositionId();

                Optional<EntryCandidateSnapshotEntity> snapshotOpt =
                        entryCandidateSnapshotRepository.findByOpenOrderId(openOrderId);

                if (snapshotOpt.isEmpty()) {
                    // Guard: if positionId is already linked to any snapshot, don't
                    // fall back — a profile match would create a duplicate.
                    if (entryCandidateSnapshotRepository
                            .findFirstByPositionIdOrderByIdDesc(positionId).isPresent()) {
                        continue;
                    }
                    // Fallback: open_order_id was never stamped (snapshotId=0 at placement time).
                    // Try matching by symbol + expiry + position_type + userId.
                    snapshotOpt = fallbackMatch(container, sp.getUserId());
                    if (snapshotOpt.isEmpty()) {
                        continue;
                    }
                    log.warn("RECONCILE_FALLBACK no snapshot for openOrderId={} (symbol={} positionId={}), matched by position profile",
                            openOrderId, container.getSymbol(), positionId);
                }

                EntryCandidateSnapshotEntity snapshot = snapshotOpt.get();

                if (snapshot.getPositionId() != null) {
                    continue; // already linked — idempotent
                }

                // -----------------------------
                // 🔧 Repair the linkage
                // -----------------------------
                if (snapshot.getOpenOrderId() == null) {
                    snapshot.setOpenOrderId(openOrderId);
                }
                snapshot.setPositionId(positionId);
                snapshot.setOpenedAt(Instant.now());
                entryCandidateSnapshotRepository.save(snapshot);

                PositionTechSnapshotEntity tech =
                        PositionTechSnapshotEntity.from(snapshot);

                PositionGexSnapshotEntity gex =
                        PositionGexSnapshotEntity.from(snapshot);

                positionEntrySnapshotRecorder.recordOnOpen(positionId, tech, gex);

                log.info(
                    "RECONCILED_ENTRY symbol={} openOrderId={} positionId={}",
                    container.getSymbol(),
                    openOrderId,
                    positionId
                );

                repaired++;

                // ---------------------------------------
                // Optional: repair outcome if already closed
                // ---------------------------------------
                if ("Closed".equalsIgnoreCase(container.getStatus())) {
                    positionOutcomeRecorder.recordClosedPosition(container);
                    log.info(
                        "RECONCILED_OUTCOME symbol={} positionId={}",
                        container.getSymbol(),
                        positionId
                    );
                }
            }
        }

        if (repaired > 0) {
            log.info("EntryLinkReconciliation completed — repaired {} positions", repaired);
        }
    }

    private static final DateTimeFormatter EXP_FMT = DateTimeFormatter.ofPattern("M/d/yy");

    private Optional<EntryCandidateSnapshotEntity> fallbackMatch(OrderTxsContainer container, long userId) {
        LocalDate expiry = parseFirstExpiry(container.getExpDates());
        if (expiry == null) return Optional.empty();
        String positionType = inferPositionType(container);
        if (positionType == null) return Optional.empty();
        List<EntryCandidateSnapshotEntity> matches = entryCandidateSnapshotRepository.findTopUnlinkedByProfile(
                container.getSymbol(), expiry, positionType, userId);
        return matches.isEmpty() ? Optional.empty() : Optional.of(matches.get(0));
    }

    private static LocalDate parseFirstExpiry(String expDates) {
        if (expDates == null || expDates.isBlank()) return null;
        String first = expDates.split(",")[0].trim();
        try {
            return LocalDate.parse(first, EXP_FMT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String inferPositionType(OrderTxsContainer container) {
        if (container.getOrderTxTableRows() == null) return null;
        String legs = container.getOrderTxTableRows().stream()
                .filter(r -> r != null && r.getLegsSummary() != null)
                .min((a, b) -> Long.compare(a.getOrderId(), b.getOrderId()))
                .map(OrderTxTableRow::getLegsSummary)
                .orElse(null);
        if (legs == null) return null;
        boolean hasPut  = legs.contains(" P ");
        boolean hasCall = legs.contains(" C ");
        if (hasPut && hasCall) return "IRON_CONDOR";
        if (hasPut)  return "PUT_VERTICAL";
        if (hasCall) return "CALL_VERTICAL";
        return null;
    }

    /**
     * Re-record outcomes for closed positions that have no position_outcome row.
     * Idempotent — the recorder skips positions that already have outcomes.
     * Recovers positions that failed outcome recording due to transient errors
     * (e.g. unrecognized enum value in position_tech_snapshot at time of close).
     */
    @Transactional
    public void repairMissingOutcomes(AccountContext ctx) {
        Iterable<SymbolPositions> allSymbols = symbolPositionsRepository.findByUserId(ctx.userId());
        int repaired = 0;

        for (SymbolPositions sp : allSymbols) {
            if (sp.getPositionContainers() == null) continue;

            for (OrderTxsContainer container : sp.getPositionContainers()) {
                if (!"Closed".equalsIgnoreCase(container.getStatus())) continue;
                positionOutcomeRecorder.recordClosedPosition(container);
                repaired++;
            }
        }

        if (repaired > 0) {
            log.debug("RepairMissingOutcomes processed {} closed containers for user={}", repaired, ctx.userId());
        }
    }

    /**
     * OPEN order = earliest orderId in container.
     */
    private Optional<OrderTxTableRow> findOpenRow(OrderTxsContainer c) {
        if (c.getOrderTxTableRows() == null || c.getOrderTxTableRows().isEmpty()) {
            return Optional.empty();
        }

        return c.getOrderTxTableRows()
                .stream()
                .filter(r -> r != null)
                .min((a, b) -> Long.compare(a.getOrderId(), b.getOrderId()));
    }
}
