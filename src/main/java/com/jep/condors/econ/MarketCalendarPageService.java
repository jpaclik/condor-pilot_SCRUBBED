package com.jep.condors.econ;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import com.jep.condors.scheduling.MarketCalendarHelper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MarketCalendarPageService {

    private final EconCalendarService econCalendarService;
    private final MarketCalendarHelper marketCalendarHelper;

    public record DayCell(
            String date,
            String dayOfWeek,
            String window,
            List<String> events,
            boolean marketClosed,
            boolean monthlyExp
    ) {}

    public record MonthView(
            String label,
            String yearMonth,
            List<DayCell> days
    ) {}

    public List<MonthView> buildCalendar(int months) {
        YearMonth start = YearMonth.now();
        YearMonth end   = start.plusMonths(months - 1);

        List<EconCalendarService.EconEvent> econEvents =
                econCalendarService.getInRange(start.atDay(1), end.atEndOfMonth());

        Map<YearMonth, Set<LocalDate>> closedByMonth = fetchClosedWeekdays(start, months);

        List<MonthView> result = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            YearMonth ym = start.plusMonths(i);
            result.add(buildMonth(ym, econEvents,
                    closedByMonth.getOrDefault(ym, Set.of())));
        }
        return result;
    }

    private Map<YearMonth, Set<LocalDate>> fetchClosedWeekdays(YearMonth start, int months) {
        record Pair(YearMonth ym, CompletableFuture<Set<LocalDate>> future) {}

        List<Pair> futures = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            YearMonth ym = start.plusMonths(i);
            futures.add(new Pair(ym,
                    CompletableFuture.supplyAsync(
                            () -> marketCalendarHelper.getClosedWeekdays(ym))));
        }

        Map<YearMonth, Set<LocalDate>> result = new HashMap<>();
        for (Pair p : futures) {
            try {
                result.put(p.ym(), p.future().get(10, TimeUnit.SECONDS));
            } catch (Exception e) {
                // fail-open: month gets no closure markers
            }
        }
        return result;
    }

    private MonthView buildMonth(YearMonth ym,
                                  List<EconCalendarService.EconEvent> econEvents,
                                  Set<LocalDate> closedWeekdays) {
        String label     = ym.getMonth().getDisplayName(TextStyle.FULL, Locale.US) + " " + ym.getYear();
        String yearMonth = ym.toString();

        List<DayCell> days = new ArrayList<>();
        LocalDate day = ym.atDay(1);
        LocalDate last = ym.atEndOfMonth();
        while (!day.isAfter(last)) {
            days.add(buildDay(day, econEvents, closedWeekdays));
            day = day.plusDays(1);
        }
        return new MonthView(label, yearMonth, days);
    }

    private DayCell buildDay(LocalDate date,
                              List<EconCalendarService.EconEvent> econEvents,
                              Set<LocalDate> closedWeekdays) {
        String window = computeWindow(date);

        List<String> events = econEvents.stream()
                .filter(e -> e.date().equals(date))
                .map(EconCalendarService.EconEvent::type)
                .toList();

        return new DayCell(
                date.toString(),
                date.getDayOfWeek().name(),
                window,
                events,
                closedWeekdays.contains(date),
                isMonthlyExp(date)
        );
    }

    private static String computeWindow(LocalDate date) {
        if (isInGexWindow(date))  return "GEX";
        if (isInEconWindow(date)) return "ECON";
        return "NONE";
    }

    static boolean isMonthlyExp(LocalDate date) {
        return ExpirationsHelper.isMonthlyExpiration(date);
    }

    static LocalDate monthlyExpiryFor(LocalDate date) {
        return ExpirationsHelper.monthlyExpirationFor(date.getYear(), date.getMonthValue());
    }

    static boolean isInGexWindow(LocalDate date) {
        LocalDate expiry = monthlyExpiryFor(date);
        if (expiry.isAfter(date)) {
            expiry = monthlyExpiryFor(date.minusMonths(1));
        }
        LocalDate windowStart = expiry.with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY));
        LocalDate windowEnd   = windowStart.plusDays(6);
        return !date.isBefore(windowStart) && !date.isAfter(windowEnd);
    }

    static LocalDate findNextMonthlyExpiry(LocalDate from) {
        LocalDate candidate = monthlyExpiryFor(from);
        long dte = ChronoUnit.DAYS.between(from, candidate);
        if (dte < 35) {
            candidate = monthlyExpiryFor(from.plusMonths(1));
        }
        return candidate;
    }

    static boolean isInEconWindow(LocalDate date) {
        if (isInGexWindow(date)) return false;
        long dte = ChronoUnit.DAYS.between(date, findNextMonthlyExpiry(date));
        return dte >= 35 && dte <= 45;
    }
}
