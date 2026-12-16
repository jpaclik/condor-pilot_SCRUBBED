package com.jep.condors.candidate.watch;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.scheduling.MarketCalendarHelper;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsWrapper;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class WatcherGuards {

    private final MarketCalendarHelper marketCalendarHelper;

    public enum TradingWindow { ECON, GEX, NONE }

    // Market hours (ET)
    private static final LocalTime OPEN = LocalTime.of(9, 35);
    private static final LocalTime CLOSE = LocalTime.of(15, 45);

    // ECON entry window
    private static final int MIN_DTE = 35;
    private static final int MAX_DTE = 45;

    // GEX window — next monthly is roughly 15–30 DTE
    private static final int GEX_MIN_DTE = 14;
    private static final int GEX_MAX_DTE = 32;

    private static final Set<String> WEEKLY_ELIGIBLE = Set.of(
            // ETFs
            "SPY", "QQQ", "IWM", "GLD",
            // Mega-cap single stocks with deep weekly liquidity
            "AAPL", "MSFT", "AMZN", "TSLA", "NVDA", "META"
    );

    public boolean isMarketHours() {
        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return false;
        }
        LocalTime now = LocalTime.now();
        return !now.isBefore(OPEN) && !now.isAfter(CLOSE);
    }

    public boolean isWithinGexWindow() {
        LocalDate today = LocalDate.now();
        LocalDate lastMonthly = ExpirationsHelper.findMostRecentMonthlyExpiration();
        // GEX window: Wednesday after monthly expiry through the following Tuesday (7 calendar days)
        LocalDate windowStart = lastMonthly.with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY));
        LocalDate windowEnd = windowStart.plusDays(6);
        return !today.isBefore(windowStart) && !today.isAfter(windowEnd);
    }

    public TradingWindow getCurrentWindow() {
        if (isWithinGexWindow())   return TradingWindow.GEX;
        if (isWithinEntryWindow()) return TradingWindow.ECON;
        return TradingWindow.NONE;
    }

    public boolean isWithinEntryWindow() {
        if (isWithinGexWindow()) return true;
        LocalDate monthly = ExpirationsHelper.findClosestMonthlyExpiration(40);
        long monthlyDte = ChronoUnit.DAYS.between(LocalDate.now(), monthly);
        return monthlyDte >= MIN_DTE && monthlyDte <= MAX_DTE;
    }

    public LocalDate getExpirationDate( String symbol, ExpirationsWrapper wrapper ) {
        if (isWithinGexWindow()) {
            boolean allowWeeklies = WEEKLY_ELIGIBLE.contains(symbol);
            return allowWeeklies
                    ? ExpirationsHelper.findClosestExpirationWithinWindow(GEX_MIN_DTE, GEX_MAX_DTE, wrapper, true)
                    : ExpirationsHelper.findClosestMonthlyExpiration((GEX_MIN_DTE + GEX_MAX_DTE) / 2);
        }
        boolean allowWeeklies = WEEKLY_ELIGIBLE.contains(symbol);
        if (!allowWeeklies) {
            return ExpirationsHelper.findClosestMonthlyExpiration(40);
        }
        return ExpirationsHelper.findClosestExpirationWithinWindow(
                MIN_DTE,
                MAX_DTE,
                wrapper,
                true
        );
    }
    
    public int getDte(String symbol, ExpirationsWrapper wrapper) {
        LocalDate expiration = getExpirationDate(symbol, wrapper);
        if (expiration == null) {
            return Integer.MAX_VALUE;
        }
        return (int) ChronoUnit.DAYS
                .between(LocalDate.now(), expiration);
    }
    
    // Monthly expiration if in window; otherwise nearest Friday in window.
    public LocalDate getCurrentExpirationDate() {
        if (isWithinGexWindow()) {
            // During GEX window, target the next monthly (~15–30 DTE)
            return ExpirationsHelper.findNextMonthlyExpiration();
        }
        LocalDate monthly = ExpirationsHelper.findClosestMonthlyExpiration(40);
        LocalDate today = LocalDate.now();
        long monthlyDte = ChronoUnit.DAYS.between(today, monthly);
        if (monthlyDte >= MIN_DTE && monthlyDte <= MAX_DTE) {
            return monthly;
        }
        return findBestFridayInWindow();
    }

    private LocalDate findBestFridayInWindow() {
        LocalDate today = LocalDate.now();
        LocalDate friday = today.with(TemporalAdjusters.next(DayOfWeek.FRIDAY));
        int mid = (MIN_DTE + MAX_DTE) / 2;
        LocalDate best = null;
        long bestDiff = Long.MAX_VALUE;
        while (!friday.isAfter(today.plusDays(MAX_DTE + 7))) {
            long dte = ChronoUnit.DAYS.between(today, friday);
            if (dte >= MIN_DTE && dte <= MAX_DTE) {
                long diff = Math.abs(dte - mid);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = friday;
                }
            }
            friday = friday.plusWeeks(1);
        }
        return best;
    }
    
    public boolean isWeeklyEligible(String symbol) {
        return WEEKLY_ELIGIBLE.contains(symbol);
    }

    public record ExpirationOption(String date, int dte, String type) {}

    public List<ExpirationOption> getAvailableExpirations() {
        LocalDate today = LocalDate.now();

        if (isWithinGexWindow()) {
            LocalDate monthly = ExpirationsHelper.findNextMonthlyExpiration();
            int dte = (int) ChronoUnit.DAYS.between(today, monthly);
            return List.of(new ExpirationOption(monthly.toString(), dte, "MONTHLY"));
        }

        List<ExpirationOption> result = new ArrayList<>();

        LocalDate monthly = ExpirationsHelper.findClosestMonthlyExpiration(40);
        long monthlyDte = ChronoUnit.DAYS.between(today, monthly);
        if (monthlyDte >= MIN_DTE && monthlyDte <= MAX_DTE) {
            result.add(new ExpirationOption(monthly.toString(), (int) monthlyDte, "MONTHLY"));
        }

        LocalDate weekly = findBestFridayInWindow();
        if (weekly != null && !weekly.equals(monthly)) {
            long weeklyDte = ChronoUnit.DAYS.between(today, weekly);
            result.add(new ExpirationOption(weekly.toString(), (int) weeklyDte, "WEEKLY"));
        }

        result.sort(Comparator.comparingInt(ExpirationOption::dte));
        return result;
    }

    // V1 stub — safe, conservative
    public int getCurrentDte() {
        LocalDate today = LocalDate.now();
        LocalDate expiration = getCurrentExpirationDate();

        if (expiration == null) {
            // Defensive fallback — treat as out of window
            return Integer.MAX_VALUE;
        }

        return (int) ChronoUnit.DAYS.between(today, expiration);
    }
}
