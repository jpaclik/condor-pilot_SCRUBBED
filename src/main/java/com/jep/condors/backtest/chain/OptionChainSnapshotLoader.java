package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

/**
 * Batch-loads historical option chain data from ThetaData into option_chain_snapshot.
 *
 * Usage:
 *   1. Set thetadata.enabled=true in application-local.properties
 *   2. Start ThetaData terminal: java -jar ThetaTerminalv3.jar
 *   3. POST /backtest/chain/load-range?symbol=AAPL&expiration=2026-06-20&startDate=...&endDate=...
 *
 * Loads are idempotent — skips any (symbol, date, expiration) already in the table.
 */
@Service
@RequiredArgsConstructor
public class OptionChainSnapshotLoader {

    private static final Logger log = LoggerFactory.getLogger(OptionChainSnapshotLoader.class);

    private final ThetaDataClient client;
    private final ThetaDataProperties props;
    private final OptionChainSnapshotRepository repository;

    /**
     * Loads the full option chain (calls + puts, all strikes) for one symbol+expiration on one date.
     *
     * @return number of rows persisted (0 = already exists or no data)
     */
    public int loadChainForDate(String symbol, String expiration, LocalDate date) {
        if (!props.isEnabled()) {
            log.warn("ThetaData disabled (thetadata.enabled=false)");
            return 0;
        }
        if (repository.existsBySymbolAndSnapshotDateAndExpiration(symbol, date, expiration)) {
            log.info("Already loaded: symbol={} exp={} date={} — skipping", symbol, expiration, date);
            return 0;
        }

        long dte = ChronoUnit.DAYS.between(date, LocalDate.parse(expiration));
        if (dte < 0) {
            log.warn("Expiration {} is before snapshot date {} — skipping", expiration, date);
            return 0;
        }

        List<Map<String, Object>> rows = client.fetchGreeksEod(symbol, expiration, date);
        if (rows.isEmpty()) {
            log.warn("No data: symbol={} exp={} date={}", symbol, expiration, date);
            return 0;
        }

        LocalDateTime capturedAt = LocalDateTime.now();
        List<OptionChainSnapshotEntity> entities = rows.stream()
                .filter(r -> withinStrikeRange(r, 0.35))
                .map(r -> toEntity(r, symbol, expiration, date, (int) dte, capturedAt))
                .toList();

        repository.saveAll(entities);
        log.info("Loaded chain: symbol={} exp={} date={} rows={}", symbol, expiration, date, entities.size());
        return entities.size();
    }

    /** Loads all symbol×expiration combinations for a single date. */
    public int loadChainsForDate(List<String> symbols, List<String> expirations, LocalDate date) {
        int total = 0;
        for (String symbol : symbols) {
            for (String expiration : expirations) {
                total += loadChainForDate(symbol, expiration, date);
            }
        }
        return total;
    }

    /** Loads one symbol+expiration across a date range, skipping weekends. */
    public int loadChainDateRange(String symbol, String expiration, LocalDate startDate, LocalDate endDate) {
        int total = 0;
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            if (cursor.getDayOfWeek().getValue() <= 5) {
                total += loadChainForDate(symbol, expiration, cursor);
            }
            cursor = cursor.plusDays(1);
        }
        log.info("Range load complete: symbol={} exp={} {} to {} — {} rows",
                symbol, expiration, startDate, endDate, total);
        return total;
    }

    /** Delegates to ThetaData to list available expirations for a symbol. */
    public List<String> fetchExpirations(String symbol) {
        return client.fetchExpirations(symbol);
    }

    // ------------------------------------------------------------------

    private boolean withinStrikeRange(Map<String, Object> r, double maxPct) {
        Double strike = ThetaDataClient.dbl(r, "strike");
        Double underlying = ThetaDataClient.dbl(r, "underlying_price");
        if (strike == null || underlying == null || underlying == 0) return true;
        return Math.abs(strike - underlying) / underlying <= maxPct;
    }

    private OptionChainSnapshotEntity toEntity(
            Map<String, Object> r, String symbol, String expiration,
            LocalDate date, int dte, LocalDateTime capturedAt) {

        Double bid = ThetaDataClient.dbl(r, "bid");
        Double ask = ThetaDataClient.dbl(r, "ask");
        Double mid = (bid != null && ask != null) ? (bid + ask) / 2.0 : null;

        String right = ThetaDataClient.str(r, "right");
        String optionType = right != null && right.toLowerCase().startsWith("p") ? "P" : "C";

        return OptionChainSnapshotEntity.builder()
                .symbol(symbol)
                .snapshotDate(date)
                .expiration(expiration)
                .strike(ThetaDataClient.dbl(r, "strike"))
                .optionType(optionType)
                .bid(bid)
                .ask(ask)
                .mid(mid)
                .delta(ThetaDataClient.dbl(r, "delta"))
                .gamma(ThetaDataClient.dbl(r, "gamma"))
                .theta(ThetaDataClient.dbl(r, "theta"))
                .vega(ThetaDataClient.dbl(r, "vega"))
                .impliedVol(ThetaDataClient.dbl(r, "implied_vol"))
                .openInterest(ThetaDataClient.integer(r, "open_interest"))
                .volume(ThetaDataClient.integer(r, "volume"))
                .underlyingPrice(ThetaDataClient.dbl(r, "underlying_price"))
                .dte(dte)
                .source("THETADATA")
                .capturedAt(capturedAt)
                .build();
    }
}
