package com.jep.condors.analytics.learning;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.analytics.learning.scan.LearningCandidateOutcomeLinker;
import com.jep.condors.analytics.outcome.postprocess.PositionOutcomePostProcessor;
import com.jep.condors.bot.BotAccountContextProvider;
import com.jep.condors.scheduling.MarketCalendarHelper;
import com.jep.tw.shared.data.AccountContext;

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
public class LearningDatasetScheduler {

    private final PositionOutcomePostProcessor postProcessor;
    private final LearningDatasetLinkerService linkerService;
    private final LearningCandidateOutcomeLinker outcomeLinker;
    private final MarketCalendarHelper marketCalendarHelper;
    private final BotAccountContextProvider botAccountContextProvider;

    /**
     * Full EOD pipeline — safe to run manually or via schedule, all steps are idempotent.
     *
     * Order matters:
     *   1. Post-process: backfills spread_width, P&L%, timestamps from order transactions
     *   2. Shadow trade linker: links resolved shadow trades to learning snapshots
     *   3. Outcome linker: labels entry_candidate_snapshots as TRADED_WIN/LOSS/NOT_TRADED
     *
     * Steps 2 and 3 depend on step 1 having run first (need accurate P&L to label outcomes).
     */
    public void runEodPipeline(long userId) {
        log.info("EOD pipeline starting at {}", LocalTime.now());

        log.info("EOD [1/3] post-processing closed positions");
        postProcessor.postProcessAllUnprocessed(userId);

        log.info("EOD [2/3] linking resolved shadow trades");
        linkerService.linkResolvedShadowTrades(userId);

        log.info("EOD [3/3] linking candidate outcomes");
        outcomeLinker.linkOutcomes(userId);

        log.info("EOD pipeline complete at {}", LocalTime.now());
    }

    // Runs at 18:30 ET daily — after market close and shadow trade resolver (18:00 ET)
    @Scheduled(cron = "0 30 18 * * MON-FRI", zone = "America/New_York")
    public void runScheduled() {
        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return;
        }
        List<AccountContext> allAccounts = new ArrayList<>(AccountContext.ALL_ACCOUNTS);
        allAccounts.addAll(botAccountContextProvider.getActiveBotContexts());
        for (AccountContext ctx : allAccounts) {
            runEodPipeline(ctx.userId());
        }
    }
}
