package com.jep.condors.analytics.learning.scan;

import java.time.LocalDate;
import java.time.LocalTime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.scheduling.MarketCalendarHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class LearningScanScheduler {

    private final ScanCandidatesForLearningService scanService;
    private final MarketCalendarHelper marketCalendarHelper;

    // Market-hours learning scan:
    // Runs hourly from 10:15 → 15:15 ET
    @Scheduled(cron = "0 15 10-15 * * MON-FRI")
    public void runLearningScan() {

        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return;
        }

        log.info("Starting scheduled learning scan at {}", LocalTime.now());
        scanService.scan();
    }
}
