package com.jep.condors.gex.maintain;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.PositionsDataHelper;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.PricingAttemptEnum;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Closes a directional DEBIT vertical on a PAPER account by recording a synthetic "Filled" closing
 * {@link OrderRow}: Sell-to-Close the bought (near-ATM) leg, Buy-to-Close the sold (far-OTM) leg,
 * priceEffect=Credit. The mirror of {@code ManualDebitPositionOpener}. Never touches the Tasty API.
 *
 * <p>Once the synthetic fill is synced via {@link ProcessTastyOrderTxs#process}, the existing
 * pipeline ({@code ArrangePositions}) sees no remaining open legs, marks the container Closed, and
 * calls {@code PositionOutcomeRecorder.recordClosedPosition} automatically — so container-close and
 * outcome recording need no wiring here.
 *
 * <p>Paper-only is a hard safety invariant: a debit must never close on a live account.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DebitCloseExecutor {

    private final PositionsDataHelper positionsDataHelper;
    private final OrderRowRepository orderRowRepository;
    private final ProcessTastyOrderTxs processTastyOrderTxs;

    public record Result(boolean ok, String message, long orderId) {}

    /**
     * @param positionId          the open debit position id (for logging / idempotency)
     * @param boughtStrike        the bought (long, near-ATM) leg strike — Sell-to-Close
     * @param soldStrike          the sold (short, far-OTM) leg strike — Buy-to-Close
     * @param exitCreditPerSpread current spread mark (credit received per spread, >= 0)
     */
    public Result close(AccountContext ctx, int positionId, String symbol, String expirationDate,
                        int contracts, float boughtStrike, float soldStrike, boolean isCall,
                        float exitCreditPerSpread) {

        // Paper-only hard guard — a debit must never close on a live account.
        if (ctx == null || !ctx.isPaperMoney()) {
            log.warn("DEBIT_CLOSE_REJECTED_NON_PAPER posId={} symbol={}", positionId, symbol);
            return new Result(false, "Debit closes are paper-only", 0L);
        }
        if (exitCreditPerSpread < 0f) {
            log.warn("DEBIT_CLOSE_REJECTED_BAD_PRICE posId={} symbol={} credit={}", positionId, symbol, exitCreditPerSpread);
            return new Result(false, "Invalid exit credit", 0L);
        }

        // Idempotency: if the container is already Closed, do nothing.
        OrderTxsContainer otc = positionsDataHelper.getOrderTxsContainer(ctx.userId(), symbol, expirationDate);
        if (otc != null && "Closed".equalsIgnoreCase(otc.getStatus())) {
            log.info("DEBIT_CLOSE_NOOP_ALREADY_CLOSED posId={} symbol={}", positionId, symbol);
            return new Result(true, "Position already closed", 0L);
        }

        int qty = Math.max(1, contracts);

        // SELL to close the bought leg, BUY to close the sold leg; priceEffect=Credit.
        Order order = PositionOrderBuilder.closeDebitVerticalLimitOrder(
                qty, symbol, expirationDate, exitCreditPerSpread, boughtStrike, soldStrike, isCall, "DEBIT_CLOSE");

        OrderRow orderRow = new OrderRow(ctx.userId(), LocalDateTime.now(), order);
        orderRow.setStatus("Filled");

        long syntheticOrderId = System.currentTimeMillis();
        SmartPricingAttempt attempt = new SmartPricingAttempt(0, String.format("%.2f", exitCreditPerSpread));
        attempt.setState(PricingAttemptEnum.Complete);
        attempt.setTastyOrderId(syntheticOrderId);
        attempt.setOrderStatus("Filled");
        orderRow.getPricingAttempts().add(attempt);

        orderRowRepository.save(orderRow);

        // Sync the synthetic close into SymbolPositions → ArrangePositions closes the container
        // and records the outcome.
        processTastyOrderTxs.process(ctx);

        log.info("DEBIT_CLOSE_EXECUTED posId={} symbol={} isCall={} contracts={} exitCredit={} stc@{} btc@{} orderId={}",
                positionId, symbol, isCall, qty, String.format("%.2f", exitCreditPerSpread),
                boughtStrike, soldStrike, syntheticOrderId);
        return new Result(true, "Filled", syntheticOrderId);
    }
}
