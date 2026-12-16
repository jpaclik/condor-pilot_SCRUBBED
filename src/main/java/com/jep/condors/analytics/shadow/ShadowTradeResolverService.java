package com.jep.condors.analytics.shadow;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.OptionChainHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShadowTradeResolverService {

    private final ShadowTradeRepository shadowTradeRepository;
    private final ShadowMarketDataService marketDataService;
    private final CachedOptionChainService cachedOptionChainService;
    private final OptionChainHelper optionChainHelper;
    @Transactional
    public void resolveActiveShadowTrades() {

        List<ShadowTradeEntity> activeTrades =
                shadowTradeRepository.findByStateAndUserId(ShadowTradeState.ACTIVE, AccountContext.PAPER.userId());

        log.info("Shadow resolver found {} ACTIVE trades", activeTrades.size());

        for (ShadowTradeEntity trade : activeTrades) {
            try {
                resolveOne(trade);
            } catch (Exception ex) {
                log.error("Error resolving shadow trade id={}", trade.getId(), ex);
            }
        }
    }

    private void resolveOne(ShadowTradeEntity trade) {

        log.debug("Resolving shadow trade id={}, symbol={}, expiration={}",
                trade.getId(),
                trade.getSymbol(),
                trade.getExpiration());

        feedCurrentPrice(trade);

        ShadowTradePathStats stats =
                marketDataService.computePathStats(trade);

        log.debug(
                "Trade id={} stats: dte={}, maxProfitPct={}, maxDrawdownPct={}, finalPnlPct={}, dataGap={}",
                trade.getId(),
                stats.currentDte(),
                stats.maxProfitPct(),
                stats.maxDrawdownPct(),
                stats.finalPnlPct(),
                stats.hasDataGap()
        );

        applyDerivedMetrics(trade, stats);

        if (shouldInvalidate(trade, stats)) {
            log.warn("Invalidating trade id={} due to data gap", trade.getId());
            invalidate(trade);
            return;
        }

        if (shouldResolve(trade, stats)) {
            log.info("Resolving trade id={} (profitTargetHit={}, stopHit={}, finalPnlPct={})",
                    trade.getId(),
                    trade.getWouldHaveHitProfitTarget(),
                    trade.getWouldHaveHitStopLoss(),
                    stats.finalPnlPct());

            finalizeOutcome(trade, stats);
        } else {
            log.debug("Trade id={} remains ACTIVE", trade.getId());
        }
    }

    /* ======================
     * Price feed
     * ====================== */

    private void feedCurrentPrice(ShadowTradeEntity trade) {

        String strategy = trade.getStrategy();
        boolean isPut  = "PUT_VERTICAL".equals(strategy);
        boolean isCall = "CALL_VERTICAL".equals(strategy);

        if (!isPut && !isCall) {
            log.debug("Shadow trade id={} strategy={} not a single-leg vertical, skipping price feed",
                    trade.getId(), strategy);
            return;
        }

        Double shortStrike = isPut ? trade.getShortPutStrike() : trade.getShortCallStrike();
        Double longStrike  = isPut ? trade.getLongPutStrike()  : trade.getLongCallStrike();

        if (shortStrike == null || longStrike == null) {
            log.warn("Shadow trade id={} has no strikes — cannot feed price", trade.getId());
            return;
        }

        try {
            OptionChainsResponse chain = cachedOptionChainService.getOptionChains(
                    trade.getSymbol(),
                    trade.getExpiration().toString()
            );

            Option shortOption = optionChainHelper.getOptionForNearestStrike(isCall, shortStrike, chain);
            Option longOption  = optionChainHelper.getOptionForNearestStrike(isCall, longStrike,  chain);

            if (shortOption == null || longOption == null) {
                log.warn("Shadow trade id={}: could not resolve options for strikes {}/{} symbol={} exp={}",
                        trade.getId(), shortStrike, longStrike, trade.getSymbol(), trade.getExpiration());
                return;
            }

            float spreadMid = OptionChainHelper.currentSpreadValue(shortOption, longOption);

            LocalDate today = LocalDate.now(ZoneId.of("America/New_York"));

            marketDataService.recordDailyValue(
                    trade.getSymbol(),
                    trade.getExpiration(),
                    today,
                    spreadMid
            );

            log.debug("Shadow trade id={}: recorded spreadMid={} for {}",
                    trade.getId(), spreadMid, today);

        } catch (Exception ex) {
            log.error("Failed to feed price for shadow trade id={} symbol={} exp={}",
                    trade.getId(), trade.getSymbol(), trade.getExpiration(), ex);
        }
    }

    /* ======================
     * Derived metrics
     * ====================== */

    static void applyDerivedMetrics(
            ShadowTradeEntity trade,
            ShadowTradePathStats stats
    ) {
        trade.setMaxProfitPct(stats.maxProfitPct());
        trade.setMaxDrawdownPct(stats.maxDrawdownPct());

        trade.setWouldHaveHitProfitTarget(
                stats.maxProfitPct() >= ShadowTradeEvalConstants.PROFIT_TARGET_PCT
        );

        trade.setWouldHaveHitStopLoss(
                stats.maxDrawdownPct() <= -ShadowTradeEvalConstants.STOP_LOSS_PCT
        );

        // Capture the stop-point P&L exactly once — the first cycle the stop would have fired —
        // so it isn't lost as the trade keeps running to expiry (final_pnl_pct = held outcome).
        if (Boolean.TRUE.equals(trade.getWouldHaveHitStopLoss())
                && trade.getStopPointPnlPct() == null) {
            trade.setStopPointPnlPct(stats.finalPnlPct());
        }

        trade.setWouldHaveRequiredRoll(
                stats.maxDrawdownPct() <= -ShadowTradeEvalConstants.ROLL_PAIN_PCT
                        && !Boolean.TRUE.equals(trade.getWouldHaveHitProfitTarget())
        );
    }

    /* ======================
     * Invalidation
     * ====================== */

    private boolean shouldInvalidate(
            ShadowTradeEntity trade,
            ShadowTradePathStats stats
    ) {
        return stats.hasDataGap();
    }

    private void invalidate(ShadowTradeEntity trade) {
        trade.setState(ShadowTradeState.INVALIDATED);
        trade.setOutcome(ShadowTradeOutcome.INVALIDATED_DATA);
        trade.setResolvedAt(Instant.now());
    }

    /* ======================
     * Resolution
     * ====================== */

    static boolean shouldResolve(
            ShadowTradeEntity trade,
            ShadowTradePathStats stats
    ) {
        // Run every shadow to expiry regardless of the stop, so final_pnl_pct is the true
        // held-to-expiry outcome. The stop is recorded as an observation (would_have_hit_stop_loss
        // + stop_point_pnl_pct), not an early exit — this is what makes it a stop-vs-hold backtest.
        return stats.currentDte() <= ShadowTradeEvalConstants.FINAL_EVAL_DTE;
    }

    private void finalizeOutcome(
            ShadowTradeEntity trade,
            ShadowTradePathStats stats
    ) {
        ShadowTradeOutcome outcome;

        if (Boolean.TRUE.equals(trade.getWouldHaveHitProfitTarget())) {
            outcome = ShadowTradeOutcome.PROFIT_TARGET_HIT;

        } else if (stats.finalPnlPct() >= 0) {
            outcome = ShadowTradeOutcome.PARTIAL_PROFIT;

        } else if (Boolean.TRUE.equals(trade.getWouldHaveRequiredRoll())) {
            outcome = ShadowTradeOutcome.WOULD_HAVE_ROLLED;

        } else if (Boolean.TRUE.equals(trade.getWouldHaveHitStopLoss())) {
            outcome = ShadowTradeOutcome.STOP_LOSS_TRIGGERED;

        } else {
            outcome = ShadowTradeOutcome.MAX_LOSS;
        }

        trade.setFinalPnlPct(stats.finalPnlPct());
        trade.setOutcome(outcome);
        trade.setState(ShadowTradeState.RESOLVED);
        trade.setResolvedAt(Instant.now());
    }
}
