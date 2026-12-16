package com.jep.condors.gex.wall;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.data.GexProfileSnapshotEntity;
import com.jep.condors.gex.data.GexProfileSnapshotRepository;
import com.jep.condors.gex.data.GexSnapshotMapper;
import com.jep.condors.gex.profile.GexProfileResponse;
import com.jep.condors.gex.profile.GexProfileService;
import com.jep.condors.scheduling.MarketCalendarHelper;
import com.jep.condors.service.WatchlistService;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Captures GEX profile snapshots for every watchlist symbol against the next
 * monthly expiration. Runs 3× per day (10:00, 12:30, 15:30 ET) via
 * SchedulingService, and is also callable manually via the GEX Wall API.
 *
 * This is separate from MonitorGexPositions, which only captures snapshots for
 * symbols with open positions. This service ensures all watchlist symbols have
 * current monthly-expiration GEX data regardless of whether a position is open.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class WatchlistGexCaptureService {

    private final WatchlistService watchlistService;
    private final GexProfileService gexProfileService;
    private final GexProfileSnapshotRepository snapshotRepo;
    private final MarketCalendarHelper marketCalendarHelper;

    /**
     * Captures a GEX snapshot for every watchlist symbol against the next
     * monthly expiration. Skips gracefully on non-market days and on any
     * per-symbol error so one bad symbol never aborts the run.
     *
     * @return brief summary string (useful for the manual endpoint response)
     */
    public String capture() {
        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            log.debug("WatchlistGexCapture: skipped — not a market day");
            return "skipped: not a market day";
        }

        String expDate = ExpirationsHelper.findNextMonthlyExpiration().toString();
        List<String> symbols = watchlistService.getWatchlist(0, null);

        log.info("WatchlistGexCapture: starting — {} symbols, exp={}", symbols.size(), expDate);

        int saved   = 0;
        int skipped = 0;
        int failed  = 0;

        for (String symbol : symbols) {
            try {
                GexProfileResponse profile = gexProfileService.generateGexProfile(symbol, expDate);

                if (profile == null) {
                    log.debug("WatchlistGexCapture: {} — null profile (no chain data), skipped", symbol);
                    skipped++;
                    continue;
                }

                GexProfileSnapshotEntity entity = GexSnapshotMapper.toEntity(profile);
                if (entity == null) {
                    skipped++;
                    continue;
                }
                entity.setCapturedAt(Instant.now());
                snapshotRepo.save(entity);
                saved++;

                log.debug("WatchlistGexCapture: {} captured — put={} call={} price={}",
                        symbol,
                        profile.getMaxPutStrike(),
                        profile.getMinCallStrike(),
                        profile.getCurrentPrice());

            } catch (Exception e) {
                log.warn("WatchlistGexCapture: {} failed — {}", symbol, e.getMessage());
                failed++;
            }
        }

        String summary = String.format(
                "exp=%s  saved=%d  skipped=%d  failed=%d  total=%d",
                expDate, saved, skipped, failed, symbols.size());
        log.info("WatchlistGexCapture: complete — {}", summary);
        return summary;
    }
}
