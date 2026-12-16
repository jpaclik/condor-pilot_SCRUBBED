package com.jep.condors.shortterm;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.DayQuote;
import com.jep.tw.shared.service.tradier.marketdata.HistoricalQuoteService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class OneDteResolverService {

    private final ShortTermShadowTradeRepository repository;
    private final HistoricalQuoteService historicalQuoteService;

    @Transactional
    public void relabelResolvedOrphans() {
        List<ShortTermShadowTradeEntity> orphans =
                repository.findResolvedMissingOutcome(AccountContext.PAPER.userId());
        if (orphans.isEmpty()) return;
        log.info("1DTE relabel: {} resolved records missing outcome label", orphans.size());
        for (ShortTermShadowTradeEntity trade : orphans) {
            computeOutcome(trade);
            log.info("1DTE relabel: id={} symbol={} exp={} outcome={} pnl={}",
                    trade.getId(), trade.getSymbol(), trade.getExpiration(),
                    trade.getOutcomeLabel(), trade.getSimulatedPnl());
        }
    }

    @Transactional
    public void backfillMissingHighLow() {
        List<ShortTermShadowTradeEntity> records =
                repository.findResolvedMissingHighLow(AccountContext.PAPER.userId());

        log.info("1DTE backfill: {} records missing session_high/session_low", records.size());

        for (ShortTermShadowTradeEntity trade : records) {
            try {
                String expStr = trade.getExpiration().toString();
                List<DayQuote> quotes =
                        historicalQuoteService.getMultiDayQuotes(trade.getSymbol(), expStr, expStr);

                if (quotes == null || quotes.isEmpty()) {
                    log.warn("1DTE backfill: no quote for {} on {} — skipping id={}",
                            trade.getSymbol(), expStr, trade.getId());
                    continue;
                }

                DayQuote q = quotes.get(0);
                trade.setSessionHigh((double) q.getHigh());
                trade.setSessionLow((double) q.getLow());

                log.info("1DTE backfill: id={} {} {} high={} low={}",
                        trade.getId(), trade.getSymbol(), expStr, q.getHigh(), q.getLow());
            } catch (Exception e) {
                log.error("1DTE backfill: failed for id={} symbol={} exp={}",
                        trade.getId(), trade.getSymbol(), trade.getExpiration(), e);
            }
        }
    }

    @Transactional
    public void resolveExpiredTrades() {
        LocalDate today = LocalDate.now(ZoneId.of("America/New_York"));
        List<ShortTermShadowTradeEntity> unresolved =
                repository.findUnresolvedExpired(today, AccountContext.PAPER.userId());

        log.info("1DTE resolver: found {} unresolved expired trades", unresolved.size());

        for (ShortTermShadowTradeEntity trade : unresolved) {
            try {
                resolveOne(trade);
            } catch (Exception e) {
                log.error("1DTE resolver: failed for id={} symbol={} exp={}",
                        trade.getId(), trade.getSymbol(), trade.getExpiration(), e);
            }
        }
    }

    private void resolveOne(ShortTermShadowTradeEntity trade) {
        String expStr = trade.getExpiration().toString();

        List<DayQuote> quotes = historicalQuoteService.getMultiDayQuotes(
                trade.getSymbol(), expStr, expStr);

        if (quotes == null || quotes.isEmpty()) {
            log.warn("1DTE resolver: no historical quote for {} on {} — skipping id={}",
                    trade.getSymbol(), expStr, trade.getId());
            return;
        }

        DayQuote q = quotes.get(0);

        trade.setSessionHigh((double) q.getHigh());
        trade.setSessionLow((double) q.getLow());
        trade.setClosingPrice((double) q.getClose());
        trade.setResolvedAt(Instant.now());

        if (trade.getShortPutStrike() != null && trade.getShortCallStrike() != null
                && trade.getOpeningCredit() != null && trade.getSpreadWidth() != null) {
            computeOutcome(trade);
        }

        log.info("1DTE resolved: id={} symbol={} exp={} high={} low={} close={} outcome={} pnl={}",
                trade.getId(), trade.getSymbol(), expStr,
                q.getHigh(), q.getLow(), q.getClose(),
                trade.getOutcomeLabel(), trade.getSimulatedPnl());
    }

    private void computeOutcome(ShortTermShadowTradeEntity trade) {
        double sps    = trade.getShortPutStrike();
        double scs    = trade.getShortCallStrike();
        double width  = trade.getSpreadWidth();
        double credit = trade.getOpeningCredit();

        double low   = trade.getSessionLow();
        double high  = trade.getSessionHigh();
        double close = trade.getClosingPrice();

        boolean putBreached  = low  < sps;
        boolean callBreached = high > scs;

        String label;
        if (!putBreached && !callBreached) {
            label = "WIN";
        } else if (putBreached && callBreached) {
            label = "BOTH_BREACH";
        } else if (putBreached) {
            label = "PUT_BREACH";
        } else {
            label = "CALL_BREACH";
        }

        double putLoss  = Math.min(width, Math.max(0.0, sps - close));
        double callLoss = Math.min(width, Math.max(0.0, close - scs));
        double pnl      = (credit - putLoss - callLoss) * 100.0;

        trade.setOutcomeLabel(label);
        trade.setSimulatedPnl(pnl);
    }
}
