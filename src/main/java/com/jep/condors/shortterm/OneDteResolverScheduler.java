package com.jep.condors.shortterm;

import java.time.LocalDate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.scheduling.MarketCalendarHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class OneDteResolverScheduler {

    private final OneDteResolverService resolverService;
    private final MarketCalendarHelper marketCalendarHelper;

    @Scheduled(cron = "0 30 9 * * MON-FRI", zone = "America/New_York")
    public void resolveExpiredOneDteTrades() {
        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return;
        }
        log.info("1DTE resolver scheduler starting");
        resolverService.relabelResolvedOrphans();
        resolverService.backfillMissingHighLow();
        resolverService.resolveExpiredTrades();
        log.info("1DTE resolver scheduler complete");
    }
}
