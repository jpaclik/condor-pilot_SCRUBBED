package com.jep.condors.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.dividends.DividendsResponseWrapper;
import com.jep.tw.shared.data.tradier.dividends.DividendsResponseWrapper.Tables.CashDividend;
import com.jep.tw.shared.service.tradier.marketdata.CachedCompanyDividendsService;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class CompanyDividendsHelper {

    private static final int BATCH_SIZE = 90;

    @Autowired
    CachedCompanyDividendsService dividendsService;

    /**
     * Returns:
     *  -1  = ex-dividend TODAY (hard exclude)
     * >=0 = days until next ex-dividend
     *  0  = no ex-dividend found
     */
    public Map<String, Long> getDaysToExDividend(List<String> symbols) {

        Map<String, Long> returnedMap = new HashMap<>();
        LocalDate today = LocalDate.now();

        List<DividendsResponseWrapper> responseList = new ArrayList<>();

        // ---- NEW: batched backend calls ----
        for (int i = 0; i < symbols.size(); i += BATCH_SIZE) {
            List<String> batch =
                    symbols.subList(i, Math.min(i + BATCH_SIZE, symbols.size()));

            String batchSymbols = String.join(",", batch);
            responseList.addAll(
                    dividendsService.getCompanyDividends(batchSymbols)
            );
        }
        // -----------------------------------

        for (DividendsResponseWrapper resp : responseList) {

            String symbol = resp.getRequest();
            List<LocalDate> futureDates = new ArrayList<>();
            boolean exDivToday = false;

            if (resp.getResults() == null) {
                returnedMap.put(symbol, null);
                continue;
            }

            for (DividendsResponseWrapper.Result result : resp.getResults()) {
                if (result.getTables() == null) {
                    continue;
                }

                List<CashDividend> dividendEntries =
                        result.getTables().getCashDividends();

                if (dividendEntries == null) {
                    continue;
                }

                for (CashDividend cashDiv : dividendEntries) {

                    LocalDate exDate = cashDiv.getExDate();
                    if (exDate == null) {
                        continue;
                    }

                    if (exDate.isEqual(today)) {
                        exDivToday = true;
                        log.warn("Symbol {} has ex-dividend TODAY — hard excluded", symbol);
                        break;
                    }

                    if (exDate.isAfter(today)) {
                        futureDates.add(exDate);
                    }
                }
            }

            if (exDivToday) {
                returnedMap.put(symbol, -1L);
                continue;
            }

            if (futureDates.isEmpty()) {
                returnedMap.put(symbol, null);
                continue;
            }

            futureDates.sort(LocalDate::compareTo);
            long days = ChronoUnit.DAYS.between(today, futureDates.get(0));

            returnedMap.put(symbol, days);
            log.debug("Ex-dividend for {} in {} days", symbol, days);
        }

        return returnedMap;
    }
}
