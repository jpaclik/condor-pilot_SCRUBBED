package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

/**
 * REST endpoints for triggering ThetaData chain loads.
 * All endpoints are POST to prevent accidental browser-triggered loads.
 */
@RestController
@RequestMapping("/backtest/chain")
@RequiredArgsConstructor
public class OptionChainLoaderController {

    private final OptionChainSnapshotLoader loader;
    private final BacktestBulkLoader bulkLoader;

    /**
     * Load one symbol+expiration for a single date.
     * Example: POST /backtest/chain/load?symbol=AAPL&expiration=2026-06-20&date=2026-05-01
     */
    @PostMapping("/load")
    public String load(
            @RequestParam String symbol,
            @RequestParam String expiration,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        int rows = loader.loadChainForDate(symbol, expiration, date);
        return String.format("symbol=%s exp=%s date=%s → %d rows loaded", symbol, expiration, date, rows);
    }

    /**
     * Load all symbol×expiration combinations for a single date.
     * Example: POST /backtest/chain/load-batch?symbols=AAPL,HON&expirations=2026-06-20&date=2026-05-01
     */
    @PostMapping("/load-batch")
    public String loadBatch(
            @RequestParam List<String> symbols,
            @RequestParam List<String> expirations,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        int rows = loader.loadChainsForDate(symbols, expirations, date);
        return String.format("date=%s symbols=%s expirations=%s → %d total rows loaded",
                date, symbols, expirations, rows);
    }

    /**
     * Load one symbol+expiration across a date range (Mon–Fri only).
     * Example: POST /backtest/chain/load-range?symbol=AAPL&expiration=2026-06-20&startDate=2026-04-01&endDate=2026-05-15
     */
    @PostMapping("/load-range")
    public String loadRange(
            @RequestParam String symbol,
            @RequestParam String expiration,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        int rows = loader.loadChainDateRange(symbol, expiration, startDate, endDate);
        return String.format("symbol=%s exp=%s %s to %s → %d rows loaded",
                symbol, expiration, startDate, endDate, rows);
    }

    /**
     * List available expirations for a symbol from ThetaData.
     * Example: GET /backtest/chain/expirations?symbol=AAPL
     */
    @org.springframework.web.bind.annotation.GetMapping("/expirations")
    public List<String> expirations(@RequestParam String symbol) {
        return loader.fetchExpirations(symbol);
    }

    /**
     * Kicks off the full backtest history load in a background thread.
     * 39 symbols × 20 expirations × ~30 trading days each ≈ 4–8 hours.
     * Already-loaded symbol+date combinations are skipped (idempotent).
     * Monitor progress: SELECT expiration, COUNT(DISTINCT symbol) AS syms,
     *   COUNT(DISTINCT snapshot_date) AS dates FROM option_chain_snapshot GROUP BY expiration;
     */
    @PostMapping("/load-backtest-history")
    public String loadBacktestHistory() {
        if (bulkLoader.isRunning()) {
            return "Bulk load already in progress";
        }
        bulkLoader.startAsync();
        return "Bulk load started in background — 39 symbols × 20 expirations × ~30 days each";
    }
}
