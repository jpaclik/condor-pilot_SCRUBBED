package com.jep.condors.backtest.entry;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

/**
 * REST endpoints for triggering the entry BacktestRunner.
 * All write endpoints are POST to prevent accidental browser-triggered loads.
 */
@RestController
@RequestMapping("/backtest/entry")
@RequiredArgsConstructor
public class BacktestEntryController {

    private final BacktestEntryRunner runner;
    private final BacktestEntryCandidateRepository repository;

    /**
     * Replay entry search for a single date + expiration across all 39 symbols.
     * POST /backtest/entry/run?replayDate=2026-03-15&expiration=2026-05-15
     */
    @PostMapping("/run")
    public String run(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate replayDate,
            @RequestParam String expiration) {
        int rows = runner.runForDate(replayDate, expiration);
        return String.format("date=%s exp=%s → %d candidates recorded", replayDate, expiration, rows);
    }

    /**
     * Replay entry search across a date range for one expiration (weekdays only).
     * Runs synchronously — for large ranges use the bulk load endpoint instead.
     * POST /backtest/entry/run-range?expiration=2026-05-15&startDate=2026-03-16&endDate=2026-05-01
     */
    @PostMapping("/run-range")
    public String runRange(
            @RequestParam String expiration,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        int total = 0;
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            if (cursor.getDayOfWeek().getValue() <= 5) {
                total += runner.runForDate(cursor, expiration);
            }
            cursor = cursor.plusDays(1);
        }
        return String.format("exp=%s %s to %s → %d total candidates recorded",
                expiration, startDate, endDate, total);
    }

    /**
     * Count recorded candidates for a date + expiration.
     * GET /backtest/entry/count?replayDate=2026-03-15&expiration=2026-05-15
     */
    @GetMapping("/count")
    public long count(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate replayDate,
            @RequestParam String expiration) {
        return repository.countByReplayDateAndExpiration(replayDate, expiration);
    }
}
