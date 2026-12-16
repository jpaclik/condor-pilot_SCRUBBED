package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/backtest/ohlc")
@RequiredArgsConstructor
public class HistoricalOhlcController {

    private static final List<String> SYMBOLS = List.of(
        "BA",   "XOM",  "EEM",  "AMZN", "TXN",  "NEE",  "ARM",  "MS",
        "CVX",  "WMT",  "XLE",  "SLB",  "AAPL", "UNH",  "NFLX", "XLK",
        "HON",  "JNJ",  "TSM",  "TGT",  "C",    "IBM",  "NVDA", "DUK",
        "PG",   "IWM",  "AVGO", "PEP",  "SO",   "AMD",  "MRK",  "KO",
        "XLV",  "OXY",  "ETSY", "LOW",  "PFE",  "XLB",  "BAC",
        // Added 2026-06-21: traded symbols that were missing OHLC coverage, blocking
        // hold-to-expiry scoring of their closed positions.
        "GDX",  "DVN",  "AMAT", "WFC",  "AXP",  "CME",  "ENPH", "ABBV"
    );

    private final HistoricalOhlcLoader     loader;
    private final HistoricalOhlcRepository repository;
    private final HistoricalAtmIvLoader    atmIvLoader;
    private final HistoricalAtmIvRepository atmIvRepository;

    /**
     * POST /backtest/ohlc/load?startDate=2025-01-01&endDate=2026-05-23
     * Loads all 39 symbols for the given date range.
     */
    @PostMapping("/load")
    public String load(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        int total = loader.loadSymbols(SYMBOLS, startDate, endDate);
        return String.format("OHLC load complete: %d to %d → %d new rows across %d symbols",
                startDate.getYear(), endDate.getYear(), total, SYMBOLS.size());
    }

    /**
     * POST /backtest/ohlc/load-symbol?symbol=AAPL&startDate=2025-01-01&endDate=2026-05-23
     */
    @PostMapping("/load-symbol")
    public String loadSymbol(
            @RequestParam String symbol,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        int n = loader.loadSymbol(symbol, startDate, endDate);
        return String.format("symbol=%s %s to %s → %d new rows", symbol, startDate, endDate, n);
    }

    /**
     * POST /backtest/ohlc/load-bulk
     * Body: {"symbols":["TSLA","SPY"],"startDate":"2021-06-01","endDate":"2026-05-26"}
     * Returns per-symbol row counts and a summary of zero-row symbols.
     */
    @PostMapping("/load-bulk")
    public java.util.Map<String, Object> loadBulk(@RequestBody BulkLoadRequest req) {
        java.util.Map<String, Integer> perSymbol = new java.util.LinkedHashMap<>();
        java.util.List<String> zeroRows = new java.util.ArrayList<>();
        int total = 0;
        for (String symbol : req.getSymbols()) {
            int n = 0;
            try {
                n = loader.loadSymbol(symbol, req.getStartDate(), req.getEndDate());
            } catch (Exception e) {
                // logged inside loadSymbol; count stays 0
            }
            perSymbol.put(symbol, n);
            total += n;
            if (n == 0) zeroRows.add(symbol);
        }
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("totalNewRows", total);
        result.put("symbolCount", req.getSymbols().size());
        result.put("zeroRowSymbols", zeroRows);
        result.put("perSymbol", perSymbol);
        return result;
    }

    /** GET /backtest/ohlc/count?symbol=AAPL */
    @GetMapping("/count")
    public long count(@RequestParam String symbol) {
        return repository.countBySymbolAndTradeDateBetween(
                symbol, LocalDate.of(2020, 1, 1), LocalDate.now());
    }

    /**
     * POST /backtest/ohlc/load-atm-iv
     * Aggregates ATM IV from option_chain_snapshot into historical_atm_iv.
     * Safe to re-run — skips already-loaded (symbol, date) pairs.
     */
    @PostMapping("/load-atm-iv")
    public String loadAtmIv() {
        int n = atmIvLoader.loadAll();
        return String.format("ATM IV load complete: %d new rows inserted", n);
    }

    /** GET /backtest/ohlc/atm-iv-count */
    @GetMapping("/atm-iv-count")
    public long atmIvCount() {
        return atmIvRepository.count();
    }
}
