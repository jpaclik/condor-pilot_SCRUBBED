package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.DayQuote;
import com.jep.tw.shared.service.tradier.marketdata.HistoricalQuoteService;

import lombok.RequiredArgsConstructor;

/**
 * Loads historical EOD OHLC data from Tradier into historical_ohlc_snapshot.
 * (ThetaData free tier does not include stock history endpoints.)
 *
 * Usage:
 *   POST /backtest/ohlc/load?startDate=2025-01-01&endDate=2026-05-23
 *
 * Loads are idempotent — skips any (symbol, date) already present.
 */
@Service
@RequiredArgsConstructor
public class HistoricalOhlcLoader {

    private static final Logger log = LoggerFactory.getLogger(HistoricalOhlcLoader.class);

    private final HistoricalQuoteService   quoteService;
    private final HistoricalOhlcRepository repository;

    public int loadSymbol(String symbol, LocalDate startDate, LocalDate endDate) {
        List<DayQuote> quotes;
        try {
            quotes = quoteService.getMultiDayQuotes(symbol, startDate.toString(), endDate.toString());
        } catch (Exception e) {
            log.warn("Failed to fetch OHLC for symbol={}: {}", symbol, e.getMessage());
            return 0;
        }

        if (quotes == null || quotes.isEmpty()) {
            log.warn("No OHLC data: symbol={} {} to {}", symbol, startDate, endDate);
            return 0;
        }

        LocalDateTime now = LocalDateTime.now();
        List<HistoricalOhlcEntity> toSave = new ArrayList<>();

        for (DayQuote q : quotes) {
            if (q == null || q.getDate() == null) continue;

            LocalDate tradeDate;
            try {
                tradeDate = LocalDate.parse(q.getDate().toString().substring(0, 10));
            } catch (Exception e) {
                continue;
            }
            if (repository.existsBySymbolAndTradeDate(symbol, tradeDate)) continue;

            float closeF = q.getClose();
            if (!Float.isFinite(closeF) || closeF <= 0) continue;

            toSave.add(HistoricalOhlcEntity.builder()
                    .symbol(symbol)
                    .tradeDate(tradeDate)
                    .high(Float.isFinite(q.getHigh()) ? (double) q.getHigh() : null)
                    .low(Float.isFinite(q.getLow())   ? (double) q.getLow()  : null)
                    .close((double) closeF)
                    .source("TRADIER")
                    .capturedAt(now)
                    .build());
        }

        if (!toSave.isEmpty()) {
            repository.saveAll(toSave);
        }
        log.info("OHLC loaded: symbol={} {} to {} → {} new rows", symbol, startDate, endDate, toSave.size());
        return toSave.size();
    }

    public int loadSymbols(List<String> symbols, LocalDate startDate, LocalDate endDate) {
        int total = 0;
        for (String symbol : symbols) {
            try {
                total += loadSymbol(symbol, startDate, endDate);
            } catch (Exception e) {
                log.warn("OHLC load failed for symbol={}: {}", symbol, e.getMessage());
            }
        }
        return total;
    }
}
