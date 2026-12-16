package com.jep.condors.analytics.shadow;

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
public class ShadowTradeEvaluationScheduler {

    private final ShadowTradeResolverService resolverService;
    private final MarketCalendarHelper marketCalendarHelper;

    @Scheduled(cron = "0 0 10-16 * * MON-FRI", zone = "America/New_York")
    public void evaluateShadowTrades() {

        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return;
        }

        log.info("Starting shadow trade evaluation run");

        resolverService.resolveActiveShadowTrades();

        log.info("Completed shadow trade evaluation run");
    }
}
