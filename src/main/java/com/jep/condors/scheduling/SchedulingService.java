package com.jep.condors.scheduling;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.bot.BotAccountContextProvider;
import com.jep.condors.data.ordertxs.EntryLinkReconciliationService;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.maintain.FastMonitorPositions;
import com.jep.condors.gex.maintain.MonitorGexPositions;
import com.jep.condors.gex.maintain.MorningSummaryService;
import com.jep.condors.gex.wall.WatchlistGexCaptureService;
import com.jep.condors.orders.PollOrderRows;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.condors.shortterm.OneDteGexScanner;
import com.jep.condors.shortterm.OneDteSeederService;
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
public class SchedulingService {

    private final MarketCalendarHelper marketCalendarHelper;
    private final PollOrderRows pollOrderRows;
    private final ProcessTastyOrderTxs processTastyOrderTxs;
	private final AnalyzeTastyPositions analyzeTastyPositions;
	private final MonitorGexPositions monitorGexPositions;
	private final FastMonitorPositions fastMonitorPositions;
	private final EntryLinkReconciliationService entryLinkReconciliationService;
	private final OneDteGexScanner oneDteGexScanner;
	private final OneDteSeederService oneDteSeederService;
	private final WatchlistGexCaptureService watchlistGexCaptureService;
    private final MorningSummaryService morningSummaryService;
    private final BotAccountContextProvider botAccountContextProvider;

    // ── Watchlist GEX capture: 3× per day at fixed market times ─────────

    @Scheduled(cron = "0 0 10 * * MON-FRI", zone = "America/New_York")
    public void watchlistGexCaptureAM()     { if (marketCalendarHelper.isMarketDay(LocalDate.now())) watchlistGexCaptureService.capture(); }

    @Scheduled(cron = "0 30 12 * * MON-FRI", zone = "America/New_York")
    public void watchlistGexCaptureMidday() { if (marketCalendarHelper.isMarketDay(LocalDate.now())) watchlistGexCaptureService.capture(); }

    @Scheduled(cron = "0 30 15 * * MON-FRI", zone = "America/New_York")
    public void watchlistGexCapturePM()     { if (marketCalendarHelper.isMarketDay(LocalDate.now())) watchlistGexCaptureService.capture(); }

    /* Runs each weekday morning at 9:30 AM */
    @Scheduled(cron = "0 30 9 * * MON-FRI")
    public void onceEachWeekdayMorning() {
        // Tasty tokens refresh automatically via TastyTokenService
    }

    /** Seed 1 DTE GEX shadow trades at 3:00 PM ET, Monday–Friday. */
    @Scheduled(cron = "0 0 15 * * MON-FRI", zone = "America/New_York")
    public void oneDteShadowTradeEntry() {
        LocalDate today = LocalDate.now();
        if (!marketCalendarHelper.isMarketDay(today)) {
            return;
        }
        log.info("1DTE shadow trade scan starting");
        oneDteSeederService.seedAll(oneDteGexScanner.scanAll());
    }

    @Scheduled(cron = "0 0 9 * * MON-FRI", zone = "America/New_York")
    public void preMarketGapCheck() {
        LocalDate today = LocalDate.now();
        if (!marketCalendarHelper.isMarketDay(today)) {
            for (AccountContext ctx : AccountContext.ALL_ACCOUNTS) {
                morningSummaryService.sendHolidaySummary(ctx);
            }
            return;
        }
        log.info("Pre-market gap check starting at 9:00 AM ET");
        for (AccountContext ctx : allMonitoredAccounts()) {
            fastMonitorPositions.preMarketScan(ctx);
        }
        for (AccountContext ctx : AccountContext.ALL_ACCOUNTS) {
            morningSummaryService.sendMarketDaySummary(ctx);
        }
    }

    /** ALL_ACCOUNTS (LIVE + PAPER) plus any currently active bot accounts. */
    private List<AccountContext> allMonitoredAccounts() {
        List<AccountContext> all = new ArrayList<>(AccountContext.ALL_ACCOUNTS);
        all.addAll(botAccountContextProvider.getActiveBotContexts());
        return all;
    }

    private static final ZoneId MARKET_ZONE = ZoneId.of("America/New_York");

    private static final LocalTime STABLE_MARKET_START = LocalTime.of(10, 0);   // 10:00
    private static final LocalTime STABLE_MARKET_END   = LocalTime.of(15, 45);  // 15:45
    private static final int MONITOR_POSITIONS_MINUTES = 2;
    private static final int GEX_SNAPSHOT_MINUTES = 30;
    private static final Duration MONITOR_PREP_OFFSET  = Duration.ofMinutes(2);

    // Broader "market hours" for the 5s / 30s tasks
    private static final LocalTime MARKET_START = LocalTime.of(9, 30);
    private static final LocalTime MARKET_END   = LocalTime.of(16, 0);
    private static final LocalTime FAST_MONITOR_START = LocalTime.of(9, 32);
    private static final LocalTime GEX_SNAPSHOT_START = LocalTime.of(9, 45);

    // last-run markers to avoid double execution
    private volatile ZonedDateTime last5SecondRun;
    private volatile ZonedDateTime last30SecondRun;
    private volatile ZonedDateTime lastMonitorRun;
    private volatile ZonedDateTime lastMonitorPrepRun;
    private volatile ZonedDateTime lastGexSnapshotRun;

    /**
     * Master tick: once per second, we decide what to run.
     */
    @Scheduled(fixedRate = 1000L)
    public void marketTick() {
        ZonedDateTime now = ZonedDateTime.now(MARKET_ZONE);

        LocalDate today = now.toLocalDate();
        LocalTime time = now.toLocalTime();

        if (!marketCalendarHelper.isMarketDay(today)) {
            return;
        }

        if ( isWithinMarketHours( time )) {
	        everyFiveSeconds(now, time, false);
	        everyThirtySeconds(now, time, false);
	        prepForFiveMinuteTasks(now, time, false);
	        everyTwoMinutes(now, time, false);
	        everyThirtyMinutes(now, time, false);
        }
    }

    public void everyFiveSeconds(ZonedDateTime now, LocalTime time, boolean isTesting ) {
    	if( !isTesting ) {
	        if (last5SecondRun != null) {
	            Duration sinceLast = Duration.between(last5SecondRun, now);
	            if (sinceLast.getSeconds() < 5) {
	                return;
	            }
	        }
	
	        last5SecondRun = now;
	        log.trace("Every 5 seconds");
    	}
        
        for (AccountContext ctx : allMonitoredAccounts()) {
            pollOrderRows.processOrderRowRecords(isTesting, ctx);
        }
    }

    public void everyThirtySeconds(ZonedDateTime now, LocalTime time, boolean isTesting ) {
    	if( !isTesting ) {
	        if (last30SecondRun != null) {
	            Duration sinceLast = Duration.between(last30SecondRun, now);
	            if (sinceLast.getSeconds() < 30) {
	                return;
	            }
	        }
	
	        last30SecondRun = now;
	        log.trace("Every 30 seconds");
    	}
    	
        for (AccountContext ctx : allMonitoredAccounts()) {
            processTastyOrderTxs.process(ctx);
            entryLinkReconciliationService.reconcile(ctx);
            entryLinkReconciliationService.repairMissingOutcomes(ctx);
        }
    }

     /**
     * Run prep exactly 2 minutes before a 5-minute boundary, when possible.
     * For a clock time T, if T + 2 minutes is a 5-minute boundary, then T is a prep minute.
     */
    public void prepForFiveMinuteTasks(ZonedDateTime now, LocalTime time, boolean isTesting ) {
    	if( !isTesting ) {
	        // Only consider once per minute, when the clock is on :00 seconds
	        if (time.getSecond() != 0) {
	            return;
	        }
	
	        long prepMinutes = MONITOR_PREP_OFFSET.toMinutes();
	        LocalTime target = time.plusMinutes(prepMinutes);
	
	        // Target time must still be within the stable window
	        if (!isWithinStableMarketWindow(target)) {
	            return;
	        }
	
	        // If the target time is not a 5-minute boundary, this is not a prep minute
	        if (!isOnMinutesBoundary(target, MONITOR_POSITIONS_MINUTES)) {
	            return;
	        }
	
	        // Avoid running prep more than once in the same minute
	        if (lastMonitorPrepRun != null && isSameMinute(now, lastMonitorPrepRun)) {
	            return;
	        }
	
	        lastMonitorPrepRun = now;
	        log.trace("Prep for 5 minutes");
    	}
    	
        // TODO: call your real "prep for monitor positions" method here
    }

    public void everyTwoMinutes(ZonedDateTime now, LocalTime time, boolean isTesting ) {
    	if( !isTesting ) {
    		if (time.isBefore(FAST_MONITOR_START)) {
    		    return;
    		}

    		if (!isOnMinutesBoundary(time, MONITOR_POSITIONS_MINUTES)) {
    		    return;
    		}
	
	        if (lastMonitorRun != null && isSameMinute(now, lastMonitorRun)) {
	            return;
	        }
	
	        lastMonitorRun = now;
	        log.trace("Every 2 minutes");
    	}
    	for (AccountContext ctx : allMonitoredAccounts()) {
            fastMonitorPositions.fastScan(ctx);
        }
    }

    public void everyThirtyMinutes(ZonedDateTime now, LocalTime time, boolean isTesting ) {
    	if( !isTesting ) {
    		if (time.isBefore(GEX_SNAPSHOT_START)) {
    		    return;
    		}

    		boolean isFirstGexRun = time.equals(GEX_SNAPSHOT_START);

    		if (!isFirstGexRun && !isOnOffsetMinutesBoundary(time, GEX_SNAPSHOT_START, GEX_SNAPSHOT_MINUTES)) {
    		    return;
    		}
	
	        if (lastGexSnapshotRun != null && isSameMinute(now, lastGexSnapshotRun)) {
	            return;
	        }
	
	        lastGexSnapshotRun = now;
	        log.trace("Every 30 minutes (GEX snapshot)");
    	}
    	for (AccountContext ctx : allMonitoredAccounts()) {
            List<IronCondorMonitorResponse> icmRespList = analyzeTastyPositions.processPositions(true, ctx);
            monitorGexPositions.monitorPositions(icmRespList);
        }
    }

    private boolean isWithinMarketHours(LocalTime time) {
        if (time.isBefore(MARKET_START)) {
            return false;
        }
        if (time.isAfter(MARKET_END)) {
            return false;
        }
        return true;
    }

    private boolean isWithinStableMarketWindow(LocalTime time) {
        if (time.isBefore(STABLE_MARKET_START)) {
            return false;
        }
        if (time.isAfter(STABLE_MARKET_END)) {
            return false;
        }
        return true;
    }

    private boolean isOnMinutesBoundary(LocalTime time, int minutes) {
        if (time.isAfter(STABLE_MARKET_END)) {
            return false;
        }
        return time.getMinute() % minutes == 0;
    }
    
    private boolean isOnOffsetMinutesBoundary(LocalTime time, LocalTime start, int minutes) {
        if (time.isBefore(start)) {
            return false;
        }

        long minutesSinceStart =
                Duration.between(start, time).toMinutes();

        return minutesSinceStart % minutes == 0;
    }

    private boolean isSameMinute(ZonedDateTime a, ZonedDateTime b) {
        if (!a.toLocalDate().equals(b.toLocalDate())) {
            return false;
        }
        LocalTime ta = a.toLocalTime();
        LocalTime tb = b.toLocalTime();
        if (ta.getHour() != tb.getHour()) {
            return false;
        }
        if (ta.getMinute() != tb.getMinute()) {
            return false;
        }
        return true;
    }
}
