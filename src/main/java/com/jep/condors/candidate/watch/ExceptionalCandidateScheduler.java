package com.jep.condors.candidate.watch;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.bot.BotExecutionService;
import com.jep.condors.bot.BotSearchProfile;
import com.jep.condors.candidate.watch.WatcherGuards.TradingWindow;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.StagedSearchOrch;
import com.jep.condors.gex.search.stage.support.SearchProfile;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "condor.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ExceptionalCandidateScheduler {

    private final StagedSearchOrch searchOrch;
    private final ExceptionalCandidateWatcher watcher;
    private final ExceptionalCandidateAlertService alertService;
    private final WatcherGuards guards;
    private final BotExecutionService botExecutionService;

    /** Every 30 minutes during market hours. */
    @Scheduled(cron = "0 */30 * * * MON-FRI")
    public void schedulesRun() {
        runInternal(false);
    }

    // Called from test endpoint
    public void testRun() {
        runInternal(true);
    }

    private void runInternal(boolean isTesting) {

        if (!guards.isMarketHours() && !isTesting) {
            return;
        }

        if (!guards.isWithinEntryWindow() && !isTesting) {
            return;
        }

        TradingWindow window = guards.getCurrentWindow();
        SearchProfile aggressiveProfile = resolveProfile(window);
        if (aggressiveProfile == null) {
            return;
        }

        String expirationDate = guards.getCurrentExpirationDate().toString();

        // ── Primary AGGRESSIVE search (always runs) ────────────────────────
        List<UiSpreadCandidateRow> aggressiveRows = searchOrch.search(expirationDate, aggressiveProfile);

        Instant runAt = Instant.now();
        for (AccountContext ctx : AccountContext.ALL_ACCOUNTS) {
            List<ExceptionalCandidate> exceptional = watcher.evaluate(aggressiveRows, ctx, runAt);
            if (!exceptional.isEmpty()) {
                alertService.alert(exceptional, ctx);
            }
        }

        botExecutionService.execute(aggressiveRows, BotSearchProfile.AGGRESSIVE, expirationDate, window);

        // ── Additional profile searches — only when active bots need them ──
        Set<BotSearchProfile> additionalProfiles = botExecutionService.additionalProfilesNeeded();

        if (additionalProfiles.contains(BotSearchProfile.MODERATE)) {
            SearchProfile moderateProfile = BotSearchProfile.MODERATE.toSearchProfile(window);
            List<UiSpreadCandidateRow> moderateRows = searchOrch.search(expirationDate, moderateProfile);
            botExecutionService.execute(moderateRows, BotSearchProfile.MODERATE, expirationDate, window);
        }

        if (additionalProfiles.contains(BotSearchProfile.CONSERVATIVE)) {
            SearchProfile conservativeProfile = BotSearchProfile.CONSERVATIVE.toSearchProfile(window);
            List<UiSpreadCandidateRow> conservativeRows = searchOrch.search(expirationDate, conservativeProfile);
            botExecutionService.execute(conservativeRows, BotSearchProfile.CONSERVATIVE, expirationDate, window);
        }
    }

    private SearchProfile resolveProfile(TradingWindow window) {
        return switch (window) {
            case GEX  -> SearchProfile.GEX_AGGRESSIVE;
            case ECON -> SearchProfile.ECON_AGGRESSIVE;
            case NONE -> null;
        };
    }
}
