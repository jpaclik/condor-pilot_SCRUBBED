package com.jep.condors.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.tw.shared.data.tradier.calendar.Calendar;
import com.jep.tw.shared.data.tradier.calendar.Calendar__1;
import com.jep.tw.shared.data.tradier.calendar.Day;
import com.jep.tw.shared.data.tradier.calendar.Days;
import com.jep.tw.shared.service.tradier.marketdata.MarketCalendarService;

@ExtendWith(MockitoExtension.class)
class MarketCalendarHelperClosedDaysTest {

    @Mock MarketCalendarService marketCalendarService;
    @InjectMocks MarketCalendarHelper sut;

    @Test
    void getClosedWeekdays_returnsHolidayWeekday() throws IOException {
        // May 25, 2026 is Memorial Day (Monday) — a closed weekday
        when(marketCalendarService.getMarketCalendar("5", "2026"))
                .thenReturn(calendarWithDays(
                        day("2026-05-25", "closed"),
                        day("2026-05-01", "open")
                ));

        Set<LocalDate> closed = sut.getClosedWeekdays(YearMonth.of(2026, 5));

        assertThat(closed).contains(LocalDate.of(2026, 5, 25));
        assertThat(closed).doesNotContain(LocalDate.of(2026, 5, 1));
    }

    @Test
    void getClosedWeekdays_excludesWeekends() throws IOException {
        // Saturday should not be in the closed-weekday set even if status=closed
        when(marketCalendarService.getMarketCalendar("5", "2026"))
                .thenReturn(calendarWithDays(
                        day("2026-05-02", "closed")  // Saturday
                ));

        Set<LocalDate> closed = sut.getClosedWeekdays(YearMonth.of(2026, 5));

        assertThat(closed).isEmpty();
    }

    @Test
    void getClosedWeekdays_returnsEmptySetOnIoException() throws IOException {
        when(marketCalendarService.getMarketCalendar("5", "2026"))
                .thenThrow(new IOException("timeout"));

        Set<LocalDate> closed = sut.getClosedWeekdays(YearMonth.of(2026, 5));

        assertThat(closed).isEmpty();
    }

    // ---- helpers ----

    private Calendar calendarWithDays(Day... days) {
        Days d = new Days();
        d.day = List.of(days);
        Calendar__1 c1 = new Calendar__1();
        c1.days = d;
        Calendar cal = new Calendar();
        cal.calendar = c1;
        return cal;
    }

    private Day day(String date, String status) {
        Day d = new Day();
        d.date = date;
        d.status = status;
        return d;
    }
}
