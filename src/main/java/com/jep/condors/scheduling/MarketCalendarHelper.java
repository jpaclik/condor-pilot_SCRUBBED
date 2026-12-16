package com.jep.condors.scheduling;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.calendar.Calendar;
import com.jep.tw.shared.data.tradier.calendar.Day;
import com.jep.tw.shared.data.tradier.calendar.Days;
import com.jep.tw.shared.data.tradier.calendar.Open;
import com.jep.tw.shared.data.tradier.calendar.Postmarket;
import com.jep.tw.shared.data.tradier.calendar.Premarket;
import com.jep.tw.shared.service.tradier.marketdata.MarketCalendarService;

@Service
public class MarketCalendarHelper {

    @Autowired
    private MarketCalendarService marketCalendarService;

    /**
     * Returns true if:
     *  - The given date is an "open" market day according to the Tradier calendar.
     *  - AND if the date is today, the current time is within premarket/open/postmarket.
     *
     * If the date is not today, we only care that the status is "open".
     */
    public boolean isMarketDay(LocalDate date) {
        if (date == null) {
            return false;
        }

        String month = Integer.toString(date.getMonthValue());
        String year = Integer.toString(date.getYear());

        Calendar calendar;
        try {
            calendar = marketCalendarService.getMarketCalendar(month, year);
        } catch (IOException e) {
            // If the API call fails, treat as "not a market day" to be safe.
            // You can add logging here if desired.
            return false;
        }

        if (calendar == null
                || calendar.calendar == null
                || calendar.calendar.days == null
                || calendar.calendar.days.day == null
                || calendar.calendar.days.day.isEmpty()) {
            return false;
        }

        String targetDate = date.toString(); // "yyyy-MM-dd"
        Day matchingDay = findDay(calendar.calendar.days, targetDate);

        if (matchingDay == null) {
            return false;
        }

        if (matchingDay.status == null || !matchingDay.status.equalsIgnoreCase("open")) {
            return false;
        }

        // For dates in the future/past, just knowing it's an open day is enough.
        LocalDate today = LocalDate.now();
        if (!date.isEqual(today)) {
            return true;
        }

        // For "today", check if the market is CURRENTLY open in any session.
        LocalTime now = LocalTime.now();
        DateTimeFormatter timeFormatter = DateTimeFormatter.ofPattern("HH:mm");

        if (matchingDay.premarket != null) {
            if (isWithin(matchingDay.premarket, now, timeFormatter)) {
                return true;
            }
        }

        if (matchingDay.open != null) {
            if (isWithin(matchingDay.open, now, timeFormatter)) {
                return true;
            }
        }

        if (matchingDay.postmarket != null) {
            if (isWithin(matchingDay.postmarket, now, timeFormatter)) {
                return true;
            }
        }

        return false;
    }

    private Day findDay(Days days, String targetDate) {
        for (Day d : days.day) {
            if (d != null && targetDate.equals(d.date)) {
                return d;
            }
        }
        return null;
    }

    private boolean isWithin(Premarket session, LocalTime now, DateTimeFormatter formatter) {
        return isWithin(session.start, session.end, now, formatter);
    }

    private boolean isWithin(Open session, LocalTime now, DateTimeFormatter formatter) {
        return isWithin(session.start, session.end, now, formatter);
    }

    private boolean isWithin(Postmarket session, LocalTime now, DateTimeFormatter formatter) {
        return isWithin(session.start, session.end, now, formatter);
    }

    /**
     * Returns the set of weekday dates in the given month that the market is closed
     * (i.e., holidays — weekends are excluded since they are visually obvious).
     * Returns an empty set if the Tradier call fails.
     */
    public Set<LocalDate> getClosedWeekdays(YearMonth yearMonth) {
        String month = Integer.toString(yearMonth.getMonthValue());
        String year  = Integer.toString(yearMonth.getYear());
        try {
            Calendar calendar = marketCalendarService.getMarketCalendar(month, year);
            if (calendar == null
                    || calendar.calendar == null
                    || calendar.calendar.days == null
                    || calendar.calendar.days.day == null) {
                return Collections.emptySet();
            }
            return calendar.calendar.days.day.stream()
                    .filter(d -> d != null && d.date != null
                            && (d.status == null || !d.status.equalsIgnoreCase("open")))
                    .map(d -> LocalDate.parse(d.date))
                    .filter(date -> {
                        DayOfWeek dow = date.getDayOfWeek();
                        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY;
                    })
                    .collect(Collectors.toSet());
        } catch (IOException e) {
            return Collections.emptySet();
        }
    }

    private boolean isWithin(String start, String end, LocalTime now, DateTimeFormatter formatter) {
        if (start == null || end == null) {
            return false;
        }

        LocalTime startTime = LocalTime.parse(start, formatter);
        LocalTime endTime = LocalTime.parse(end, formatter);

        if (now.isBefore(startTime)) {
            return false;
        }

        if (now.isAfter(endTime)) {
            return false;
        }

        return true;
    }
}
