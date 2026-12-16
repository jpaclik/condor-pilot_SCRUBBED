package com.jep.condors.econ;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.scheduling.MarketCalendarHelper;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;

@ExtendWith(MockitoExtension.class)
class MarketCalendarPageServiceTest {

    @Mock EconCalendarService econCalendarService;
    @Mock MarketCalendarHelper marketCalendarHelper;

    @InjectMocks MarketCalendarPageService sut;

    // ---- static window logic ----

    @Test
    void monthlyExpirationFor_april2026() {
        assertThat(ExpirationsHelper.monthlyExpirationFor(2026, 4))
                .isEqualTo(LocalDate.of(2026, 4, 17));
    }

    @Test
    void monthlyExpirationFor_june2026_adjustsForJuneteenth() {
        // June 19 2026 (3rd Friday) is Juneteenth — should roll back to June 18
        assertThat(ExpirationsHelper.monthlyExpirationFor(2026, 6))
                .isEqualTo(LocalDate.of(2026, 6, 18));
    }

    @Test
    void isMonthlyExp_trueOnThirdFriday() {
        assertThat(MarketCalendarPageService.isMonthlyExp(LocalDate.of(2026, 4, 17))).isTrue();
    }

    @Test
    void isMonthlyExp_falseOnOtherDay() {
        assertThat(MarketCalendarPageService.isMonthlyExp(LocalDate.of(2026, 4, 18))).isFalse();
    }

    @Test
    void isInGexWindow_trueOnWindowStart() {
        // Window after Apr 17: Apr 22 (Wed) through Apr 28 (Tue)
        assertThat(MarketCalendarPageService.isInGexWindow(LocalDate.of(2026, 4, 22))).isTrue();
    }

    @Test
    void isInGexWindow_trueOnWindowEnd() {
        assertThat(MarketCalendarPageService.isInGexWindow(LocalDate.of(2026, 4, 28))).isTrue();
    }

    @Test
    void isInGexWindow_falseOneDayBeforeWindow() {
        assertThat(MarketCalendarPageService.isInGexWindow(LocalDate.of(2026, 4, 21))).isFalse();
    }

    @Test
    void isInGexWindow_falseOneDayAfterWindow() {
        assertThat(MarketCalendarPageService.isInGexWindow(LocalDate.of(2026, 4, 29))).isFalse();
    }

    @Test
    void isInEconWindow_trueAt44Dte() {
        // Mar 4, 2026 → Apr 17 = 44 days; not in GEX window
        assertThat(MarketCalendarPageService.isInEconWindow(LocalDate.of(2026, 3, 4))).isTrue();
    }

    @Test
    void isInEconWindow_trueAt35Dte() {
        // Mar 13, 2026 → Apr 17 = 35 days
        assertThat(MarketCalendarPageService.isInEconWindow(LocalDate.of(2026, 3, 13))).isTrue();
    }

    @Test
    void isInEconWindow_falseAt34Dte() {
        // Mar 14, 2026 → Apr 17 = 34 days
        assertThat(MarketCalendarPageService.isInEconWindow(LocalDate.of(2026, 3, 14))).isFalse();
    }

    @Test
    void isInEconWindow_falseAt46Dte() {
        // Mar 2, 2026 → Apr 17 = 46 days
        assertThat(MarketCalendarPageService.isInEconWindow(LocalDate.of(2026, 3, 2))).isFalse();
    }

    @Test
    void isInEconWindow_falseWhenInGexWindow() {
        // Apr 23 is in the GEX window → ECON should be false even if DTE were in range
        assertThat(MarketCalendarPageService.isInEconWindow(LocalDate.of(2026, 4, 23))).isFalse();
    }

    // ---- buildCalendar integration ----

    @Test
    void buildCalendar_returnsRequestedMonthCount() {
        when(econCalendarService.getInRange(any(), any())).thenReturn(List.of());
        when(marketCalendarHelper.getClosedWeekdays(any(YearMonth.class))).thenReturn(Set.of());

        List<MarketCalendarPageService.MonthView> result = sut.buildCalendar(3);

        assertThat(result).hasSize(3);
    }

    @Test
    void buildCalendar_eachMonthHasCorrectDayCount() {
        when(econCalendarService.getInRange(any(), any())).thenReturn(List.of());
        when(marketCalendarHelper.getClosedWeekdays(any(YearMonth.class))).thenReturn(Set.of());

        List<MarketCalendarPageService.MonthView> result = sut.buildCalendar(1);

        YearMonth current = YearMonth.now();
        assertThat(result.get(0).days()).hasSize(current.lengthOfMonth());
    }

    @Test
    void buildCalendar_exactlyOneMonthlyExpPerMonth() {
        when(econCalendarService.getInRange(any(), any())).thenReturn(List.of());
        when(marketCalendarHelper.getClosedWeekdays(any(YearMonth.class))).thenReturn(Set.of());

        List<MarketCalendarPageService.MonthView> result = sut.buildCalendar(3);

        for (MarketCalendarPageService.MonthView month : result) {
            long expCount = month.days().stream()
                    .filter(MarketCalendarPageService.DayCell::monthlyExp)
                    .count();
            assertThat(expCount).isEqualTo(1);
        }
    }

    @Test
    void buildCalendar_econEventAppearsOnCorrectDay() {
        LocalDate cpiDate = LocalDate.now().with(
                java.time.temporal.TemporalAdjusters.firstDayOfMonth()).plusDays(7);
        EconCalendarService.EconEvent cpi = new EconCalendarService.EconEvent("CPI", "CPI", cpiDate);

        when(econCalendarService.getInRange(any(), any())).thenReturn(List.of(cpi));
        when(marketCalendarHelper.getClosedWeekdays(any(YearMonth.class))).thenReturn(Set.of());

        List<MarketCalendarPageService.MonthView> result = sut.buildCalendar(1);

        MarketCalendarPageService.DayCell cell = result.get(0).days().stream()
                .filter(d -> d.date().equals(cpiDate.toString()))
                .findFirst()
                .orElseThrow();
        assertThat(cell.events()).contains("CPI");
    }

    @Test
    void buildCalendar_holidayMarkedAsClosed() {
        LocalDate holiday = LocalDate.now().with(
                java.time.temporal.TemporalAdjusters.firstDayOfMonth()).plusDays(1);

        when(econCalendarService.getInRange(any(), any())).thenReturn(List.of());
        when(marketCalendarHelper.getClosedWeekdays(any(YearMonth.class))).thenReturn(Set.of(holiday));

        List<MarketCalendarPageService.MonthView> result = sut.buildCalendar(1);

        MarketCalendarPageService.DayCell cell = result.get(0).days().stream()
                .filter(d -> d.date().equals(holiday.toString()))
                .findFirst()
                .orElseThrow();
        assertThat(cell.marketClosed()).isTrue();
    }
}
