package com.jep.condors.gex.open;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.PricingAttemptEnum;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Manual (UI "Open" button) opener for a directional DEBIT vertical on a PAPER account.
 *
 * <p>Mirrors {@code BotPositionOpener.openDebitPosition}: the debit is recorded as a synthetic
 * "Filled" {@link OrderRow} (BTO near-ATM bought leg, STO far-OTM sold leg, priceEffect=Debit) and is
 * NEVER sent to the Tasty API. This is deliberate — the manual credit path runs through the Tasty
 * paper sandbox + a credit-shaped smart-pricing engine that must not handle a debit, and the dark-launch
 * keeps debit fully simulated. Kept separate from {@code BotPositionOpener} so the tested bot path is
 * untouched; keep the two synthetic-fill blocks in sync if the mechanism changes.
 *
 * <p>Paper-only is a hard safety invariant: a debit must never open on a live account.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ManualDebitPositionOpener {

    private final OrderRowRepository orderRowRepository;
    private final EntryCandidateSnapshotRepository snapshotRepository;
    private final ProcessTastyOrderTxs processTastyOrderTxs;

    public record Result(boolean ok, String message, long orderId) {}

    /**
     * @param ctx          current account context (must be paper)
     * @param symbol       underlying
     * @param expirationDate "YYYY-MM-DD"
     * @param contracts    number of contracts (>= 1)
     * @param soldStrike   the sold (short) leg strike — the far-OTM leg
     * @param boughtStrike the bought (long) leg strike — the near-ATM leg
     * @param midDebit     debit magnitude (positive dollars per spread)
     * @param isCall       true = call debit, false = put debit
     * @param snapshotId   entry_candidate_snapshot id to link (nullable)
     */
    public Result open(AccountContext ctx, String symbol, String expirationDate, int contracts,
                       float soldStrike, float boughtStrike, float midDebit, boolean isCall, Long snapshotId) {

        // Paper-only hard guard — a debit must never open on a live account.
        if (ctx == null || !ctx.isPaperMoney()) {
            log.warn("MANUAL_DEBIT_REJECTED_NON_PAPER symbol={}", symbol);
            return new Result(false, "Debit opens are paper-only", 0L);
        }
        if (midDebit <= 0f) {
            log.warn("MANUAL_DEBIT_REJECTED_BAD_PRICE symbol={} debit={}", symbol, midDebit);
            return new Result(false, "Invalid debit price", 0L);
        }
        int qty = Math.max(1, contracts);

        // BUY the near-ATM (bought) leg, SELL the far-OTM (sold) leg; priceEffect=Debit.
        Order order = PositionOrderBuilder.openDebitVerticalLimitOrder(
                qty, symbol, expirationDate, midDebit, boughtStrike, soldStrike, isCall, "MANUAL");

        OrderRow orderRow = new OrderRow(ctx.userId(), LocalDateTime.now(), order);
        orderRow.setStatus("Filled");
        orderRow.setEntryCandidateSnapshotId(snapshotId == null ? 0L : snapshotId);

        // processPaper() requires a non-zero tastyOrderId in the pricing attempt.
        long syntheticOrderId = System.currentTimeMillis();
        SmartPricingAttempt attempt = new SmartPricingAttempt(0, String.format("%.2f", midDebit));
        attempt.setState(PricingAttemptEnum.Complete);
        attempt.setTastyOrderId(syntheticOrderId);
        attempt.setOrderStatus("Filled");
        orderRow.getPricingAttempts().add(attempt);

        orderRowRepository.save(orderRow);

        // Stamp the synthetic orderId onto the snapshot so EntryLinkReconciliationService can link
        // it to the positionId once the OrderRow is processed into SymbolPositions.
        if (snapshotId != null) {
            snapshotRepository.findById(snapshotId).ifPresentOrElse(snapshot -> {
                if (snapshot.getOpenOrderId() == null) {
                    snapshot.setOpenOrderId(syntheticOrderId);
                    snapshotRepository.save(snapshot);
                    log.debug("MANUAL_DEBIT_SNAPSHOT_LINKED snapshotId={} openOrderId={}", snapshotId, syntheticOrderId);
                }
            }, () -> log.warn("MANUAL_DEBIT_SNAPSHOT_NOT_FOUND snapshotId={}", snapshotId));
        }

        // Sync the synthetic fill into SymbolPositions so the monitor picks it up.
        processTastyOrderTxs.process(ctx);

        log.info("MANUAL_DEBIT_POSITION_OPENED userId={} symbol={} isCall={} contracts={} debit={} sold@{} bought@{} orderId={}",
                ctx.userId(), symbol, isCall, qty, String.format("%.2f", midDebit), soldStrike, boughtStrike, syntheticOrderId);
        return new Result(true, "Filled", syntheticOrderId);
    }
}
