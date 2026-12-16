package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

/**
 * Bulk-loads historical option chain data for the full backtest window.
 *
 * Symbols: top 39 by entry_candidate_snapshot frequency (Dec 2025 – May 2026).
 *   Note: ARM went public Sep 2023 — it will have no data for 2022/early-2023 expirations;
 *   the loader skips empty responses gracefully.
 *
 * Expirations: monthly 3rd-Friday expiries covering 5 macro regimes:
 *   2022       — full bear market, Fed rate-shock (4 expirations)
 *   2023       — bear-market recovery + AI bull run, SVB collapse (4 expirations)
 *   2024       — pre-election bull, Yen-carry VIX-65 spike, Trump rally (4 expirations)
 *   2026       — original window: bull run + tariff crash + recovery (7 expirations)
 *
 * Date range per expiry: expiry-minus-60 to expiry-minus-14 days (the DTE 14–60 entry window).
 * The OptionChainSnapshotLoader skips already-loaded symbol+date combinations, so
 * re-running this loader is safe and idempotent.
 *
 * Runs in a single background thread — does not block the HTTP response.
 * Progress: SELECT expiration, COUNT(DISTINCT symbol) syms, COUNT(DISTINCT snapshot_date) dates
 *           FROM option_chain_snapshot GROUP BY expiration ORDER BY expiration;
 */
@Service
@RequiredArgsConstructor
public class BacktestBulkLoader {

    private static final Logger log = LoggerFactory.getLogger(BacktestBulkLoader.class);

    private static final List<String> SYMBOLS = List.of(
        "BA",   "XOM",  "EEM",  "AMZN", "TXN",  "NEE",  "ARM",  "MS",
        "CVX",  "WMT",  "XLE",  "SLB",  "AAPL", "UNH",  "NFLX", "XLK",
        "HON",  "JNJ",  "TSM",  "TGT",  "C",    "IBM",  "NVDA", "DUK",
        "PG",   "IWM",  "AVGO", "PEP",  "SO",   "AMD",  "MRK",  "KO",
        "XLV",  "OXY",  "ETSY", "LOW",  "PFE",  "XLB",  "BAC"
    );

    // All expiry windows: date range = expiry-60d to expiry-14d (DTE 14–60 entry window).
    private static final List<ExpiryWindow> EXPIRY_WINDOWS = List.of(

        // ── 2022: full bear market, Fed rate-shock ────────────────────────────
        new ExpiryWindow("2022-03-18", LocalDate.of(2022,  1, 17), LocalDate.of(2022,  3,  4)),
        new ExpiryWindow("2022-06-17", LocalDate.of(2022,  4, 18), LocalDate.of(2022,  6,  3)),
        new ExpiryWindow("2022-09-16", LocalDate.of(2022,  7, 18), LocalDate.of(2022,  9,  2)),
        new ExpiryWindow("2022-12-16", LocalDate.of(2022, 10, 17), LocalDate.of(2022, 12,  2)),

        // ── 2023: recovery + AI bull run, SVB collapse (Mar) ─────────────────
        new ExpiryWindow("2023-03-17", LocalDate.of(2023,  1, 16), LocalDate.of(2023,  3,  3)),
        new ExpiryWindow("2023-06-16", LocalDate.of(2023,  4, 17), LocalDate.of(2023,  6,  2)),
        new ExpiryWindow("2023-09-15", LocalDate.of(2023,  7, 17), LocalDate.of(2023,  9,  1)),
        new ExpiryWindow("2023-12-15", LocalDate.of(2023, 10, 16), LocalDate.of(2023, 12,  1)),

        // ── 2024: pre-election bull, Yen-carry VIX-65 spike (Aug 5), Trump rally ──
        new ExpiryWindow("2024-03-15", LocalDate.of(2024,  1, 15), LocalDate.of(2024,  3,  1)),
        new ExpiryWindow("2024-06-21", LocalDate.of(2024,  4, 22), LocalDate.of(2024,  6,  7)),
        new ExpiryWindow("2024-09-20", LocalDate.of(2024,  7, 22), LocalDate.of(2024,  9,  6)), // Yen carry unwind in hold window
        new ExpiryWindow("2024-12-20", LocalDate.of(2024, 10, 21), LocalDate.of(2024, 12,  6)),

        // ── 2026: original window — bull run, tariff crash, recovery ─────────
        new ExpiryWindow("2026-01-16", LocalDate.of(2025, 11, 19), LocalDate.of(2026,  1,  2)),
        new ExpiryWindow("2026-02-20", LocalDate.of(2025, 12, 22), LocalDate.of(2026,  2,  6)),
        new ExpiryWindow("2026-03-20", LocalDate.of(2026,  1, 19), LocalDate.of(2026,  3,  6)),
        new ExpiryWindow("2026-04-17", LocalDate.of(2026,  2, 16), LocalDate.of(2026,  4,  3)),
        new ExpiryWindow("2026-05-15", LocalDate.of(2026,  3, 16), LocalDate.of(2026,  5,  1)),
        new ExpiryWindow("2026-06-18", LocalDate.of(2026,  4, 20), LocalDate.of(2026,  6,  4)), // Jun 19 = Juneteenth; extended to exp-14
        new ExpiryWindow("2026-07-17", LocalDate.of(2026,  5, 18), LocalDate.of(2026,  7,  3)), // extended to exp-14; active trading window
        new ExpiryWindow("2026-08-21", LocalDate.of(2026,  6, 22), LocalDate.of(2026,  8,  7))  // future dates skipped by ThetaData until available
    );

    private final OptionChainSnapshotLoader loader;

    private volatile boolean running = false;

    /**
     * Kicks off the full backtest load in a background thread.
     * Safe to call multiple times — the loader skips already-loaded combinations.
     */
    public void startAsync() {
        if (running) {
            log.warn("Bulk load already in progress — ignoring duplicate start request");
            return;
        }
        Thread.ofVirtual().name("backtest-bulk-loader").start(this::run);
    }

    public boolean isRunning() {
        return running;
    }

    private void run() {
        running = true;
        AtomicInteger totalRows = new AtomicInteger(0);
        int totalCombinations = SYMBOLS.size() * EXPIRY_WINDOWS.size();
        int combo = 0;

        log.info("=== BACKTEST BULK LOAD STARTED: {} symbols × {} expirations (~{} combos) ===",
                SYMBOLS.size(), EXPIRY_WINDOWS.size(), SYMBOLS.size() * EXPIRY_WINDOWS.size());

        try {
            for (ExpiryWindow window : EXPIRY_WINDOWS) {
                for (String symbol : SYMBOLS) {
                    combo++;
                    log.info("[{}/{}] Loading: symbol={} exp={} {} to {}",
                            combo, totalCombinations,
                            symbol, window.expiration(), window.start(), window.end());

                    int rows = loader.loadChainDateRange(symbol, window.expiration(), window.start(), window.end());
                    totalRows.addAndGet(rows);
                }
                log.info("--- Expiry {} complete ---", window.expiration());
            }
        } catch (Exception e) {
            log.error("Bulk load failed at combo {}/{}: {}", combo, totalCombinations, e.getMessage(), e);
        } finally {
            running = false;
            log.info("=== BACKTEST BULK LOAD COMPLETE: {} total rows inserted ===", totalRows.get());
        }
    }

    private record ExpiryWindow(String expiration, LocalDate start, LocalDate end) {}
}
