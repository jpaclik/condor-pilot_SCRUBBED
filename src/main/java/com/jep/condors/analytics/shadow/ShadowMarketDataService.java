package com.jep.condors.analytics.shadow;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ShadowMarketDataService {

    private final ShadowMarketDataRepository marketDataRepository;

    public ShadowTradePathStats computePathStats(ShadowTradeEntity trade) {

        LocalDate startDate = trade.getAlertedAt()
                .atZone(ZoneId.of("America/New_York"))
                .toLocalDate();

        List<DailySpreadValue> history =
                marketDataRepository.loadDailySpreadValues(
                        trade.getSymbol(),
                        trade.getExpiration(),
                        startDate
                );

        if (history.isEmpty()) {
            return new ShadowTradePathStats(
                    0.0,
                    0.0,
                    0.0,
                    computeCurrentDte(trade),
                    true
            );
        }

        double entryValue = history.get(0).getSpreadMid();
        // DEBIT shadows carry "..._DEBIT_VERTICAL" in strategy; their P&L is the sign-inverse
        // of credit (rising spread value = profit). Credit behavior is unchanged (debit=false).
        boolean debit = trade.getStrategy() != null
                && trade.getStrategy().toUpperCase().contains("DEBIT");

        double maxProfitPct = Double.NEGATIVE_INFINITY;
        double maxDrawdownPct = Double.POSITIVE_INFINITY;

        for (DailySpreadValue day : history) {

            double pnlPct = ShadowPnlCalculator.pnlPct(debit, entryValue, day.getSpreadMid());

            maxProfitPct = Math.max(maxProfitPct, pnlPct);
            maxDrawdownPct = Math.min(maxDrawdownPct, pnlPct);
        }

        DailySpreadValue last = history.get(history.size() - 1);
        double finalPnlPct = ShadowPnlCalculator.pnlPct(debit, entryValue, last.getSpreadMid());

        boolean hasDataGap = detectDataGap(history);

        return new ShadowTradePathStats(
                maxProfitPct,
                maxDrawdownPct,
                finalPnlPct,
                computeCurrentDte(trade),
                hasDataGap
        );
    }

    @Transactional
    public void recordDailyValue(
            String symbol,
            LocalDate expiration,
            LocalDate date,
            double spreadMid
    ) {
        if (marketDataRepository.existsBySymbolAndExpirationAndDate(symbol, expiration, date)) {
            return;
        }

        DailySpreadValue v = new DailySpreadValue();
        v.setSymbol(symbol);
        v.setExpiration(expiration);
        v.setDate(date);
        v.setSpreadMid(spreadMid);

        marketDataRepository.save(v);
    }

    /* ======================
     * Helpers
     * ====================== */

    private int computeCurrentDte(ShadowTradeEntity trade) {
        return (int) ChronoUnit.DAYS.between(
                LocalDate.now(),
                trade.getExpiration()
        );
    }

    private boolean detectDataGap(List<DailySpreadValue> history) {

        for (int i = 1; i < history.size(); i++) {
            long gap = ChronoUnit.DAYS.between(
                    history.get(i - 1).getDate(),
                    history.get(i).getDate()
            );
            if (gap > ShadowTradeEvalConstants.MAX_DATA_GAP_DAYS) {
                return true;
            }
        }
        return false;
    }
}
