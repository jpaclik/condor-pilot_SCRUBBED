package com.jep.condors.econ;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

class EconCalendarServiceRangeTest {

    private final EconCalendarService sut = new EconCalendarService();

    @Test
    void getInRange_returnsCpiInRange() {
        // CPI_2026 has 2026-04-11
        List<EconCalendarService.EconEvent> events =
                sut.getInRange(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30));

        assertThat(events).anyMatch(e -> e.type().equals("CPI")
                && e.date().equals(LocalDate.of(2026, 4, 11)));
    }

    @Test
    void getInRange_returnsNfpAsFirstFridayOfMonth() {
        // First Friday of April 2026: April 3
        List<EconCalendarService.EconEvent> events =
                sut.getInRange(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30));

        assertThat(events).anyMatch(e -> e.type().equals("NFP")
                && e.date().equals(LocalDate.of(2026, 4, 3)));
    }

    @Test
    void getInRange_excludesEventsOutsideRange() {
        // Jan 2026 CPI is 2026-01-15; should not appear in April range
        List<EconCalendarService.EconEvent> events =
                sut.getInRange(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30));

        assertThat(events).noneMatch(e -> e.date().isBefore(LocalDate.of(2026, 4, 1)));
        assertThat(events).noneMatch(e -> e.date().isAfter(LocalDate.of(2026, 4, 30)));
    }

    @Test
    void getInRange_isSortedByDate() {
        List<EconCalendarService.EconEvent> events =
                sut.getInRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));

        for (int i = 1; i < events.size(); i++) {
            assertThat(events.get(i).date()).isAfterOrEqualTo(events.get(i - 1).date());
        }
    }
}
