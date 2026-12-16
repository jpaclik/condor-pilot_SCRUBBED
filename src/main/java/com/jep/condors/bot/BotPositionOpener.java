package com.jep.condors.bot;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.PricingAttemptEnum;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class BotPositionOpener {

    private final OrderRowRepository orderRowRepository;
    private final EntryCandidateSnapshotRepository snapshotRepository;

    /**
     * Creates a simulated "Filled" order row for a bot's position.
     * The caller is responsible for syncing into SymbolPositions afterward
     * via ProcessTastyOrderTxs.process().
     *
     * @return true if the position row was saved, false if skipped due to bad data
     */
    public boolean openPosition(BotEntity bot, UiSpreadCandidateRow row, String expirationDate) {

        boolean isPut  = "Put spread".equalsIgnoreCase(row.getPositionType());
        boolean isCall = "Call spread".equalsIgnoreCase(row.getPositionType());
        boolean isPutDebit  = "Put debit".equalsIgnoreCase(row.getPositionType());
        boolean isCallDebit = "Call debit".equalsIgnoreCase(row.getPositionType());

        if (isPutDebit || isCallDebit) {
            return openDebitPosition(bot, row, expirationDate, isCallDebit);
        }

        if (!isPut && !isCall) {
            log.warn("BOT_SKIP_UNSUPPORTED_TYPE bot={} symbol={} type={}", bot.getName(), row.getSymbol(), row.getPositionType());
            return false;
        }

        float shortPutStrike = 0f, longPutStrike = 0f;
        float shortCallStrike = 0f, longCallStrike = 0f;

        if (isPut) {
            float[] strikes = parseStrikes(row.getPutStrikes(), row.getSymbol(), bot.getName());
            if (strikes == null) return false;
            shortPutStrike = strikes[0];
            longPutStrike  = strikes[1];
        } else {
            float[] strikes = parseStrikes(row.getCallStrikes(), row.getSymbol(), bot.getName());
            if (strikes == null) return false;
            shortCallStrike = strikes[0];
            longCallStrike  = strikes[1];
        }

        String rawCredit = isPut ? row.getPutCredit() : row.getCallCredit();
        float midCredit = parseCreditString(rawCredit, row.getSymbol(), bot.getName());
        if (midCredit <= 0f) return false;

        // Apply slippage: fill price = mid × (1 - slippage%)
        float fillCredit = midCredit * (1.0f - bot.getSlippagePct() / 100.0f);

        int contracts = Math.max(1, suggestContracts(row, isPut) * bot.getContractMultiplier());

        Order order = PositionOrderBuilder.openCondorLimitOrder(
                contracts,
                row.getSymbol(),
                expirationDate,
                fillCredit,
                longPutStrike,
                shortPutStrike,
                shortCallStrike,
                longCallStrike,
                "BOT:" + bot.getName()
        );

        OrderRow orderRow = new OrderRow(bot.userId(), LocalDateTime.now(), order);
        orderRow.setStatus("Filled");
        orderRow.setEntryCandidateSnapshotId(row.getEntryCandidateSnapshotId());

        // processPaper() requires a non-zero tastyOrderId in the pricing attempt
        long syntheticOrderId = System.currentTimeMillis();
        SmartPricingAttempt attempt = new SmartPricingAttempt(0, String.format("%.2f", fillCredit));
        attempt.setState(PricingAttemptEnum.Complete);
        attempt.setTastyOrderId(syntheticOrderId);
        attempt.setOrderStatus("Filled");
        orderRow.getPricingAttempts().add(attempt);

        orderRowRepository.save(orderRow);

        // Stamp the synthetic orderId onto the entry_candidate_snapshot so that
        // EntryLinkReconciliationService can find this snapshot by openOrderId and
        // link it to the positionId once ArrangePositions processes the OrderRow.
        Long snapshotId = row.getEntryCandidateSnapshotId();
        if (snapshotId != null) {
            snapshotRepository.findById(snapshotId).ifPresentOrElse(snapshot -> {
                if (snapshot.getOpenOrderId() == null) {
                    snapshot.setOpenOrderId(syntheticOrderId);
                    snapshotRepository.save(snapshot);
                    log.debug("BOT_SNAPSHOT_LINKED snapshotId={} openOrderId={}", snapshotId, syntheticOrderId);
                }
            }, () -> log.warn("BOT_SNAPSHOT_NOT_FOUND snapshotId={}", snapshotId));
        }

        log.info("BOT_POSITION_OPENED bot={} userId={} symbol={} type={} contracts={} credit={} slippage={}%",
                bot.getName(), bot.userId(), row.getSymbol(), row.getPositionType(),
                contracts, String.format("%.2f", fillCredit), bot.getSlippagePct());

        return true;
    }

    /**
     * Open a paper DEBIT vertical: BUY the near-ATM (bought) leg, SELL the far-OTM (sold) leg.
     * Strikes come from the row as "sold/bought" (short/long) — see UiRowAssembler. Paper-only:
     * a debit OrderRow must never reach the live Tasty API (structural safety invariant).
     */
    private boolean openDebitPosition(BotEntity bot, UiSpreadCandidateRow row, String expirationDate, boolean isCall) {
        String strikesStr = isCall ? row.getCallStrikes() : row.getPutStrikes();
        float[] strikes = parseStrikes(strikesStr, row.getSymbol(), bot.getName()); // [0]=sold, [1]=bought
        if (strikes == null) return false;
        float soldStrike   = strikes[0];
        float boughtStrike = strikes[1];

        String rawDebit = isCall ? row.getCallCredit() : row.getPutCredit();
        float midDebit = parseCreditString(rawDebit, row.getSymbol(), bot.getName()); // positive debit magnitude
        if (midDebit <= 0f) return false;

        // Slippage works against the buyer: pay slightly MORE for a debit.
        float fillDebit = midDebit * (1.0f + bot.getSlippagePct() / 100.0f);
        int contracts = Math.max(1, suggestContracts(row, !isCall) * bot.getContractMultiplier());

        Order order = PositionOrderBuilder.openDebitVerticalLimitOrder(
                contracts, row.getSymbol(), expirationDate, fillDebit, boughtStrike, soldStrike, isCall,
                "BOT:" + bot.getName());

        OrderRow orderRow = new OrderRow(bot.userId(), LocalDateTime.now(), order);
        orderRow.setStatus("Filled");
        orderRow.setEntryCandidateSnapshotId(row.getEntryCandidateSnapshotId());

        long syntheticOrderId = System.currentTimeMillis();
        SmartPricingAttempt attempt = new SmartPricingAttempt(0, String.format("%.2f", fillDebit));
        attempt.setState(PricingAttemptEnum.Complete);
        attempt.setTastyOrderId(syntheticOrderId);
        attempt.setOrderStatus("Filled");
        orderRow.getPricingAttempts().add(attempt);

        orderRowRepository.save(orderRow);

        Long snapshotId = row.getEntryCandidateSnapshotId();
        if (snapshotId != null) {
            snapshotRepository.findById(snapshotId).ifPresentOrElse(snapshot -> {
                if (snapshot.getOpenOrderId() == null) {
                    snapshot.setOpenOrderId(syntheticOrderId);
                    snapshotRepository.save(snapshot);
                    log.debug("BOT_DEBIT_SNAPSHOT_LINKED snapshotId={} openOrderId={}", snapshotId, syntheticOrderId);
                }
            }, () -> log.warn("BOT_DEBIT_SNAPSHOT_NOT_FOUND snapshotId={}", snapshotId));
        }

        log.info("BOT_DEBIT_POSITION_OPENED bot={} userId={} symbol={} type={} contracts={} debit={} slippage={}%",
                bot.getName(), bot.userId(), row.getSymbol(), row.getPositionType(),
                contracts, String.format("%.2f", fillDebit), bot.getSlippagePct());
        return true;
    }

    private float[] parseStrikes(String strikesStr, String symbol, String botName) {
        if (strikesStr == null || !strikesStr.contains("/")) {
            log.warn("BOT_SKIP_BAD_STRIKES bot={} symbol={} strikes={}", botName, symbol, strikesStr);
            return null;
        }
        try {
            String[] parts = strikesStr.split("/");
            return new float[]{ Float.parseFloat(parts[0].trim()), Float.parseFloat(parts[1].trim()) };
        } catch (NumberFormatException e) {
            log.warn("BOT_SKIP_PARSE_STRIKES bot={} symbol={} strikes={}", botName, symbol, strikesStr);
            return null;
        }
    }

    // Mirrors the suggestContracts() logic in gexSpreads.js — keep in sync if tiers change.
    private int suggestContracts(UiSpreadCandidateRow row, boolean isPut) {
        try {
            String strikesStr = isPut ? row.getPutStrikes() : row.getCallStrikes();
            String creditStr  = isPut ? row.getPutCredit()  : row.getCallCredit();
            float credit = parseCreditString(creditStr, row.getSymbol(), "sizing");
            float[] strikes = parseStrikes(strikesStr, row.getSymbol(), "sizing");
            if (strikes == null || credit <= 0f) return 1;
            double width = Math.abs(strikes[0] - strikes[1]);
            double maxLoss = (width - credit) * 100.0;
            if (maxLoss <= 0) return 1;

            double sfty = row.getGexRisk() != null ? row.getGexRisk() : 0.0;
            if (sfty < 0.35) return 1;

            double blended = row.getBlendedScore() != null ? row.getBlendedScore() : 0.0;
            // BULLISH GEX: cap at floor size regardless of blended score.
            // NEUTRAL GEX is the favorable cohort (57% win, +7.3% avg); reserve larger sizing for it.
            int budget;
            if ("BULLISH".equals(row.getGexBias())) {
                budget = 2400;
            } else if (blended >= 0.68) {
                budget = 3000;
            } else if (blended >= 0.62) {
                budget = 2700;
            } else {
                budget = 2400;
            }

            return Math.max(1, Math.min(8, (int)(budget / maxLoss)));
        } catch (Exception e) {
            log.warn("BOT_CONTRACT_SIZING_ERROR symbol={} — defaulting to 1", row.getSymbol(), e);
            return 1;
        }
    }

    private float parseCreditString(String credit, String symbol, String botName) {
        if (credit == null || credit.isBlank()) {
            log.warn("BOT_SKIP_NULL_CREDIT bot={} symbol={}", botName, symbol);
            return 0f;
        }
        try {
            return Float.parseFloat(credit.replace("$", "").trim());
        } catch (NumberFormatException e) {
            log.warn("BOT_SKIP_PARSE_CREDIT bot={} symbol={} credit={}", botName, symbol, credit);
            return 0f;
        }
    }
}
