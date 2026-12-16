package com.jep.condors.gex.search.stage;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.jep.condors.candidate.watch.WatcherGuards;
import com.jep.condors.gex.search.WatchlistPositionFilter;
import com.jep.condors.gex.search.stage.support.AbstractSearchStage;
import com.jep.condors.gex.search.stage.support.KnobProfileDirection;
import com.jep.condors.gex.search.stage.support.KnobProvider;
import com.jep.condors.gex.search.stage.support.SearchKnobs;
import com.jep.condors.gex.search.stage.support.StageResult;
import com.jep.condors.gex.search.stage.support.TuningKnobDefinition;
import com.jep.condors.service.CompanyCalendarHelper;
import com.jep.condors.service.CompanyDividendsHelper;
import com.jep.condors.service.WatchlistService;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class LoadSymbols extends AbstractSearchStage implements KnobProvider {
    private final WatchlistService watchlistService;
    private final CompanyCalendarHelper companyCalendarHelper;
    private final CompanyDividendsHelper companyDividendsHelper;
    private final WatchlistPositionFilter watchlistPositionFilter;
    private final WatcherGuards watcherGuards;

	@Override
	public String stageKey() {
		return "load-symbols";
	}
	
	@Override
    public String stageTitle() {
        return "Load Symbols";
    }

	@Override
	public int stageOrder() {
		return 2;
	}
	
	@Override
	protected void executeStage(SearchLedger ledger, StageResult result) throws Exception {
		// Clear any previous results
        ledger.setFilteredWatchlist( null ); 
		
		List<String> filteredWatchlist = new ArrayList<>();
		
		// Read tuning knobs
		SearchKnobs knobs = ledger.getKnobs();
	    int dividendBuffer = knobs.get(EXDIV_BUFFER_DAYS);
	    int positionProximityDays = knobs.get(POSITION_PROXIMITY_DAYS);
	    int econConcurrentCap = knobs.get(ECON_CONCURRENT_CAP);
	    
	    // Start with the full symbol watchlist
        List<String> watchlistSymbols = watchlistService.getWatchlist(0, null);

        // Gather data needed to eliminate unwanted symbols
        Map<String, Map<String, Set<String>>> existingPositionsMapWithExpDate = watchlistPositionFilter.loadExistingPositions(ledger.getAccountContext());
        ledger.setExistingPositions(existingPositionsMapWithExpDate);
        Map<String, Long> earningsMap = companyCalendarHelper.getDaysToEarnings(watchlistSymbols);
        Map<String, Long> exDivsMap = companyDividendsHelper.getDaysToExDividend(watchlistSymbols);
        
        // If IC is not allowed by market regime, a partial block (one side open) must be treated
        // as a full block — opening the other side would form an IC.
        boolean allowIC = ledger.getMarketRegimeDecision() != null
                && ledger.getMarketRegimeDecision().allowIronCondors();

        // Accumulate skipped symbols here
        List<String> skippedExistingPosition = new ArrayList<>();
        List<String> skippedEarnings = new ArrayList<>();
        List<String> skippedExDiv = new ArrayList<>();
        Set<String> proximateOpenSymbols = new HashSet<>();

        LocalDate targetExp = ledger.getExpirationDateLdt();
        if (targetExp == null) {
            log.warn("LoadSymbols: targetExp is null — position proximity filter bypassed for all symbols");
        }

        // Earnings buffer: skip any symbol whose next earnings falls within the expected hold window.
        // Hold window = days from today until we'd typically close (~21 DTE), so earnings occurring
        // after that point don't affect us. Falls back to 0 (only skip earnings today) if expiration unknown.
        int earningsBuffer = targetExp != null
                ? (int) Math.max(0, ChronoUnit.DAYS.between(LocalDate.now(), targetExp) - CLOSE_DTE_TARGET)
                : 0;

        // ECON concurrent position cap — count distinct symbols with an open position proximate to targetExp
        WatcherGuards.TradingWindow currentWindow = watcherGuards.getCurrentWindow();
        int openEconPositionCount = 0;
        if (targetExp != null) {
            for (Map<String, Set<String>> bySide : existingPositionsMapWithExpDate.values()) {
                boolean hasProximate = bySide.values().stream()
                        .flatMap(Set::stream)
                        .anyMatch(expStr -> {
                            try {
                                return Math.abs(ChronoUnit.DAYS.between(LocalDate.parse(expStr), targetExp)) <= positionProximityDays;
                            } catch (Exception ignored) {
                                return false;
                            }
                        });
                if (hasProximate) openEconPositionCount++;
            }
        }

        if (econConcurrentCap > 0
                && currentWindow == WatcherGuards.TradingWindow.ECON
                && openEconPositionCount >= econConcurrentCap) {
            String capOneLiner = String.format("ECON_CAP_HIT openPositions=%d cap=%d — watchlist suppressed",
                    openEconPositionCount, econConcurrentCap);
            log.warn("LoadSymbols: {}", capOneLiner);
            buildOneLineLog(result, stageKey(), capOneLiner);
            result.diagnostic("econOpenPositions", openEconPositionCount);
            result.diagnostic("econCapHit", 1);
            result.funnel("watchlist", watchlistSymbols.size());
            result.funnel("eligible", 0);
            ledger.setFilteredWatchlist(List.of());
            ledger.setExistingPositions(existingPositionsMapWithExpDate);
            result.setSummary(String.format("ECON cap hit: %d/%d open positions — search suppressed",
                    openEconPositionCount, econConcurrentCap));
            return;
        }

        // Iterate over watchlist and eliminate unwanted symbols
        for (String symbol : watchlistSymbols) {
            if (targetExp != null && existingPositionsMapWithExpDate.containsKey(symbol)) {
                Map<String, Set<String>> bySide = existingPositionsMapWithExpDate.get(symbol);
                Set<String> proximateSides = new HashSet<>();
                for (Map.Entry<String, Set<String>> sideEntry : bySide.entrySet()) {
                    for (String expStr : sideEntry.getValue()) {
                        long daysDiff = Math.abs(ChronoUnit.DAYS.between(LocalDate.parse(expStr), targetExp));
                        if (daysDiff <= positionProximityDays) {
                            proximateSides.add(sideEntry.getKey());
                            break;
                        }
                    }
                }
                if (!proximateSides.isEmpty()) {
                    // UNKNOWN = no snapshot link, treat conservatively (block both sides).
                    // Also block entirely when IC is not allowed by market regime —
                    // opening the opposite side of a one-legged position forms an IC.
                    boolean fullyBlocked = proximateSides.contains("UNKNOWN")
                            || (proximateSides.contains("PUT") && proximateSides.contains("CALL"))
                            || !allowIC;
                    if (fullyBlocked) {
                        log.trace("{} skipped: existing position(s) {} allowIC={}", symbol, proximateSides, allowIC);
                        proximateOpenSymbols.add(symbol);
                        skippedExistingPosition.add(symbol);
                        continue;
                    }
                    // IC allowed and only one side blocked — keep in watchlist;
                    // FilterOpenPositionSide (stage 8) removes same-side candidates.
                    log.trace("{} partial open position: {} side(s) proximate, IC allowed — searching other side", symbol, proximateSides);
                }
            }

            // 0L = "no earnings date found" (e.g. ETFs) — eligible.
            // -1L = earnings today — hard exclude. >0 = days until earnings — check buffer.
            Long daysToEarnings = earningsMap.get(symbol);
            if (daysToEarnings != null && daysToEarnings < 0) {
                log.trace("{} skipped: earnings today (days={})", symbol, daysToEarnings);
                skippedEarnings.add(symbol);
                continue;
            }
            if (daysToEarnings != null && daysToEarnings > 0 && daysToEarnings <= earningsBuffer) {
                log.trace("{} skipped: earnings in {} days (hold window {}d)", symbol, daysToEarnings, earningsBuffer);
                skippedEarnings.add(symbol);
                continue;
            }

            // 0L = "no ex-div date found" — eligible. -1L = today — hard exclude.
            Long daysToExDiv = exDivsMap.get(symbol);
            if (daysToExDiv != null && daysToExDiv < 0) {
                log.trace("{} skipped: ex-dividend today (days={})", symbol, daysToExDiv);
                skippedExDiv.add(symbol);
                continue;
            }
            if (daysToExDiv != null && daysToExDiv > 0 && daysToExDiv <= dividendBuffer) {
                log.trace("{} skipped: ex-dividend in {} days", symbol, daysToExDiv);
                skippedExDiv.add(symbol);
                continue;
            }
            // This symbol made it through the filters
            filteredWatchlist.add(symbol);
        }
        
        // If the expiration is a weekly (not a 3rd Friday), restrict to weekly-eligible symbols only
        int preWeeklyCount = filteredWatchlist.size();
        if (ledger.getExpirationDateLdt() != null
                && !ExpirationsHelper.isMonthlyExpiration(ledger.getExpirationDateLdt())) {
            filteredWatchlist.removeIf(s -> !watcherGuards.isWeeklyEligible(s));
            log.info("Weekly expiration — restricted watchlist from {} to {} weekly-eligible symbols",
                    preWeeklyCount, filteredWatchlist.size());
        }

        // Publish fully-blocked symbols for stage 4's correlation filter
        ledger.setFullyBlockedPositionSymbols(new HashSet<>(proximateOpenSymbols));

        // Block symbols correlated with any proximate open position.
        // Only proximate positions (within positionProximityDays of target exp) are used —
        // a long-dated open position in a different window must not block a weekly search.
        int preCorrelationCount = filteredWatchlist.size();
        if (!proximateOpenSymbols.isEmpty()) {
            filteredWatchlist = watchlistService.filterAgainstOpenPositions(filteredWatchlist, proximateOpenSymbols);
        }
        int skippedCorrelation = preCorrelationCount - filteredWatchlist.size();

        int watchlistCount = watchlistSymbols.size();
        int eligibleCount = filteredWatchlist.size();

        result.funnel("watchlist", watchlistCount);
        result.funnel("eligible", eligibleCount);

        String oneLiner = String.format("watchlistTotal=%d, existingPositions=%d, earnings=%d, exDiv=%d, correlation=%d, remainingSymbols=%d, econOpen=%d/%d",
        		watchlistCount, skippedExistingPosition.size(), skippedEarnings.size(), skippedExDiv.size(), skippedCorrelation, eligibleCount,
        		openEconPositionCount, econConcurrentCap);
        buildOneLineLog( result, stageKey(), oneLiner);
        result.setSummary( String.format("Watchlist symbols quantity %d -> %d", watchlistCount, eligibleCount));
       
        ledger.setFilteredWatchlist( filteredWatchlist );
        ledger.setEarningsBySymbol(earningsMap);
        ledger.setExDividendBySymbol(exDivsMap);
	}

    // Positions are typically closed at ~21 DTE; earnings after this point don't affect the hold.
    private static final int CLOSE_DTE_TARGET = 21;

    public static final TuningKnobDefinition<Integer> EXDIV_BUFFER_DAYS =
            TuningKnobDefinition.intKnob(
                    "load-symbols",
                    "exDivBufferDays",
                    "Minimum days before ex-dividend allowed",
                    List.of(3, 5, 7, 10),
                    7,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Integer> POSITION_PROXIMITY_DAYS =
            TuningKnobDefinition.intKnob(
                    "load-symbols",
                    "positionProximityDays",
                    "Skip symbol if any existing position expires within N days of target expiration (0 = exact match only)",
                    List.of(0, 7, 14, 21),
                    14,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Integer> ECON_CONCURRENT_CAP =
            TuningKnobDefinition.intKnob(
                    "load-symbols",
                    "econConcurrentCap",
                    "Max open positions proximate to target expiry before ECON search is suppressed (0 = disabled)",
                    List.of(0, 3, 5, 8),
                    5,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );
}
