package com.jep.condors.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.corporate_calendar.CorporateCalendar;
import com.jep.tw.shared.data.tradier.corporate_calendar.CorporateCalendarResponse;
import com.jep.tw.shared.data.tradier.corporate_calendar.Result;
import com.jep.tw.shared.service.tradier.marketdata.CachedCompanyCalendarService;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class CompanyCalendarHelper {

    private static final int BATCH_SIZE = 90;

    @Autowired
    CachedCompanyCalendarService calendarService;

    /**
     * Returns:
     *  -1  = earnings TODAY (hard exclude)
     * >=0 = days until next earnings
     *  0  = no earnings found
     */
    public Map<String, Long> getDaysToEarnings(List<String> symbols) {

        Map<String, Long> returnedMap = new HashMap<>();
        LocalDate today = LocalDate.now();

        List<CorporateCalendarResponse> responseList = new ArrayList<>();

        // ---- NEW: batched backend calls ----
        for (int i = 0; i < symbols.size(); i += BATCH_SIZE) {
            List<String> batch =
                    symbols.subList(i, Math.min(i + BATCH_SIZE, symbols.size()));

            String batchSymbols = String.join(",", batch);
            responseList.addAll(
                    calendarService.getCompanyCalendar(batchSymbols)
            );
        }
        // -----------------------------------

        for (CorporateCalendarResponse resp : responseList) {

            String symbol = resp.getRequest();
            List<LocalDate> futureDates = new ArrayList<>();
            boolean earningsToday = false;

            if (resp.getResults() == null) {
                returnedMap.put(symbol, 0L);
                continue;
            }

            for (Result result : resp.getResults()) {
                if (result.getTables() == null) {
                    continue;
                }

                List<CorporateCalendar> corpCals =
                        result.getTables().getCorporateCalendars();

                if (corpCals == null) {
                    continue;
                }

                for (CorporateCalendar cal : corpCals) {

                    String event = cal.getEvent();
                    String begin = cal.getBeginDateTime();

                    if (event == null || begin == null) {
                        continue;
                    }

                    if (!event.toLowerCase().contains("earnings")) {
                        continue;
                    }

                    LocalDate earningsDate = LocalDate.parse(begin);

                    if (earningsDate.isEqual(today)) {
                        earningsToday = true;
                        log.warn("Symbol {} has earnings TODAY — hard excluded", symbol);
                        break;
                    }

                    if (earningsDate.isAfter(today)) {
                        futureDates.add(earningsDate);
                    }
                }
            }

            if (earningsToday) {
                returnedMap.put(symbol, -1L);
                continue;
            }

            if (futureDates.isEmpty()) {
                returnedMap.put(symbol, 0L);
                continue;
            }

            futureDates.sort(LocalDate::compareTo);
            long days =
                    ChronoUnit.DAYS.between(today, futureDates.get(0));

            returnedMap.put(symbol, days);
            log.trace("Earnings for {} in {} days", symbol, days);
        }

        return returnedMap;
    }
}
