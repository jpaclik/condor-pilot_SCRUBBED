package com.jep.condors.econ;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;

/**
 * High-impact macro event calendar.
 *
 * FOMC dates are taken from the Federal Reserve's published meeting schedule.
 * NFP (Non-Farm Payrolls) is always the first Friday of each month — computed.
 * CPI release dates are from the BLS published schedule.
 *
 * Update annually: add the new year's FOMC and CPI dates each December.
 */
@Service
public class EconCalendarService {

    public record EconEvent(
            String  name,
            String  type,    // FOMC | NFP | CPI
            LocalDate date
    ) {}

    // ----------------------------------------------------------------
    // 2026 FOMC decision dates (2nd day of each 2-day meeting)
    // Source: federalreserve.gov/monetarypolicy/fomccalendars.htm
    // ----------------------------------------------------------------
    private static final List<LocalDate> FOMC_2026 = List.of(
            LocalDate.of(2026,  1, 28),
            LocalDate.of(2026,  3, 18),
            LocalDate.of(2026,  4, 29),
            LocalDate.of(2026,  6, 10),
            LocalDate.of(2026,  7, 29),
            LocalDate.of(2026,  9, 16),
            LocalDate.of(2026, 10, 28),
            LocalDate.of(2026, 12,  9)
    );

    // ----------------------------------------------------------------
    // 2026 CPI release dates
    // Source: bls.gov/schedule/news_release/cpi.htm
    // ----------------------------------------------------------------
    private static final List<LocalDate> CPI_2026 = List.of(
            LocalDate.of(2026,  1, 15),
            LocalDate.of(2026,  2, 11),
            LocalDate.of(2026,  3, 11),
            LocalDate.of(2026,  4, 11),
            LocalDate.of(2026,  5, 13),
            LocalDate.of(2026,  6, 11),
            LocalDate.of(2026,  7, 14),
            LocalDate.of(2026,  8, 12),
            LocalDate.of(2026,  9, 11),
            LocalDate.of(2026, 10, 14),
            LocalDate.of(2026, 11, 12),
            LocalDate.of(2026, 12,  9)
    );

    /**
     * Returns all high-impact events whose date falls within the next {@code days}
     * calendar days (inclusive of today, exclusive of today + days).
     * Result is sorted ascending by date.
     */
    public List<EconEvent> getUpcoming(int days) {
        LocalDate today = LocalDate.now();
        LocalDate horizon = today.plusDays(days);

        List<EconEvent> events = new ArrayList<>();

        for (LocalDate d : FOMC_2026) {
            if (!d.isBefore(today) && d.isBefore(horizon)) {
                events.add(new EconEvent("FOMC", "FOMC", d));
            }
        }

        for (LocalDate d : CPI_2026) {
            if (!d.isBefore(today) && d.isBefore(horizon)) {
                events.add(new EconEvent("CPI", "CPI", d));
            }
        }

        // NFP: first Friday of each month — computed for the horizon window
        LocalDate cursor = today.withDayOfMonth(1);
        while (!cursor.isAfter(horizon)) {
            LocalDate nfp = cursor.with(TemporalAdjusters.firstInMonth(DayOfWeek.FRIDAY));
            if (!nfp.isBefore(today) && nfp.isBefore(horizon)) {
                events.add(new EconEvent("NFP", "NFP", nfp));
            }
            cursor = cursor.plusMonths(1);
        }

        events.sort(Comparator.comparing(EconEvent::date));
        return events;
    }

    /**
     * Days until the next event of the given type from today (inclusive).
     * Returns -1 if none found within 90 days.
     */
    public long daysUntilNext(String type) {
        LocalDate today = LocalDate.now();
        return getUpcoming(90).stream()
                .filter(e -> e.type().equals(type))
                .mapToLong(e -> e.date().toEpochDay() - today.toEpochDay())
                .findFirst()
                .orElse(-1L);
    }

    /**
     * Returns all events whose date falls within [from, to] inclusive.
     * Unlike getUpcoming(), this does not filter relative to today — it
     * returns past events too, which is required for full-month calendar rendering.
     */
    public List<EconEvent> getInRange(LocalDate from, LocalDate to) {
        List<EconEvent> result = new ArrayList<>();

        for (LocalDate d : FOMC_2026) {
            if (!d.isBefore(from) && !d.isAfter(to)) {
                result.add(new EconEvent("FOMC", "FOMC", d));
            }
        }

        for (LocalDate d : CPI_2026) {
            if (!d.isBefore(from) && !d.isAfter(to)) {
                result.add(new EconEvent("CPI", "CPI", d));
            }
        }

        LocalDate cursor = from.withDayOfMonth(1);
        while (!cursor.isAfter(to)) {
            LocalDate nfp = cursor.with(TemporalAdjusters.firstInMonth(DayOfWeek.FRIDAY));
            if (!nfp.isBefore(from) && !nfp.isAfter(to)) {
                result.add(new EconEvent("NFP", "NFP", nfp));
            }
            cursor = cursor.plusMonths(1);
        }

        result.sort(Comparator.comparing(EconEvent::date));
        return result;
    }

    /**
     * Returns all high-impact events that fall within {@code windowDays} days
     * BEFORE (and including) the given expiration date.
     *
     * Used by the defense layer to detect when a position should be closed early
     * because a vol event is about to fire near expiration.
     *
     * Example: expiration=2026-05-15, windowDays=3 → returns CPI 2026-05-13
     */
    public List<EconEvent> getNearExpiration(LocalDate expiration, int windowDays) {
        LocalDate windowStart = expiration.minusDays(windowDays);
        return allEvents().stream()
                .filter(e -> !e.date().isBefore(windowStart) && !e.date().isAfter(expiration))
                .sorted(java.util.Comparator.comparing(EconEvent::date))
                .toList();
    }

    /** All known events across all years — used for expiration-proximity checks. */
    private List<EconEvent> allEvents() {
        List<EconEvent> all = new ArrayList<>();
        for (LocalDate d : FOMC_2026) all.add(new EconEvent("FOMC", "FOMC", d));
        for (LocalDate d : CPI_2026)  all.add(new EconEvent("CPI",  "CPI",  d));
        // NFP: always 14 days before 3rd-Friday expiration — never within 3 days, skip
        return all;
    }
}
