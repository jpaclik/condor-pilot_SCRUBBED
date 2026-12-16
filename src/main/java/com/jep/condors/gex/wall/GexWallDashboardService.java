package com.jep.condors.gex.wall;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.shadow.ShadowTradeRepository;
import com.jep.condors.analytics.shadow.ShadowTradeRepository.SymbolHitRate;
import com.jep.condors.gex.data.GexProfileRowEntity;
import com.jep.condors.gex.data.GexProfileSnapshotEntity;
import com.jep.condors.gex.data.GexProfileSnapshotRepository;
import com.jep.condors.service.CompanyCalendarHelper;
import com.jep.condors.service.CompanyDividendsHelper;
import com.jep.tw.shared.data.tradier.expirations.ExpirationsHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class GexWallDashboardService {

    // Mirrors the defaults in LoadSymbols — keep in sync
    private static final int EARNINGS_BUFFER_DAYS = 21;
    private static final int EXDIV_BUFFER_DAYS    = 7;

    private static final int HIT_RATE_MIN_SAMPLE = 5;   // hide rate below this count

    private final GexProfileSnapshotRepository repo;
    private final GexWallAnalysisService gexWallAnalysisService;
    private final CompanyCalendarHelper calendarHelper;
    private final CompanyDividendsHelper dividendsHelper;
    private final ShadowTradeRepository shadowTradeRepo;

    // ----------------------------------------------------------------
    // Summary — one card per symbol, filtered to next monthly expiration
    // ----------------------------------------------------------------

    public SummaryResponse getSummary() {
        LocalDate nextMonthly   = ExpirationsHelper.findNextMonthlyExpiration();
        String    nextMonthlyStr = nextMonthly.toString();   // "2026-05-15"

        List<String> allSymbols = repo.findDistinctSymbols();

        // Filter out symbols with upcoming earnings or ex-dividend events,
        // matching the same gates used by the candidate search pipeline.
        Map<String, Long> earningsMap = calendarHelper.getDaysToEarnings(allSymbols);
        Map<String, Long> exDivMap    = dividendsHelper.getDaysToExDividend(allSymbols);

        List<String> eligible = new ArrayList<>();
        for (String s : allSymbols) {
            Long earn  = earningsMap.get(s);
            Long exDiv = exDivMap.get(s);
            // 0L = "no earnings date found" (e.g. ETFs) — eligible.
            // -1L = earnings today — hard exclude. >0 = days until earnings — check buffer.
            if (earn != null && earn < 0) {
                log.debug("GEX wall: {} excluded — earnings today", s);
                continue;
            }
            if (earn != null && earn > 0 && earn <= EARNINGS_BUFFER_DAYS) {
                log.debug("GEX wall: {} excluded — earnings in {} days", s, earn);
                continue;
            }
            // 0L = "no ex-div date found" — eligible. -1L = today — hard exclude.
            if (exDiv != null && exDiv < 0) {
                log.debug("GEX wall: {} excluded — ex-dividend today", s);
                continue;
            }
            if (exDiv != null && exDiv > 0 && exDiv <= EXDIV_BUFFER_DAYS) {
                log.debug("GEX wall: {} excluded — ex-dividend in {} days", s, exDiv);
                continue;
            }
            eligible.add(s);
        }

        Instant trendWindow = Instant.now().minus(24, ChronoUnit.HOURS);

        // Hit rate: load once, index by symbol
        Map<String, SymbolHitRate> hitRateMap = new HashMap<>();
        shadowTradeRepo.findHitRateBySymbol()
                .forEach(r -> hitRateMap.put(r.getSymbol(), r));

        List<SymbolSummary> results = new ArrayList<>();

        for (String symbol : eligible) {
            // Only consider snapshots for the upcoming monthly expiration
            Optional<GexProfileSnapshotEntity> latestOpt =
                    repo.findTopBySymbolAndExpDateOrderByCapturedAtDesc(symbol, nextMonthlyStr);
            if (latestOpt.isEmpty()) continue;   // no snapshot yet for this monthly

            GexProfileSnapshotEntity latest = latestOpt.get();

            // Stability: uses loadWindow() which falls back to last N snapshots across weekend gaps
            double stabilityScore = gexWallAnalysisService.getStabilityScore(symbol, nextMonthlyStr);

            // Wall trend vs 24h ago, same expDate only
            WallTrend trend = computeTrend(symbol, nextMonthlyStr, trendWindow, latest);

            double netGex   = computeNetGex(latest);
            double price    = latest.getCurrentPrice();
            Double putWall  = latest.getMaxPutStrike();
            Double callWall = latest.getMinCallStrike();
            Double maxPain  = latest.getMaxPainStrike();

            Double putDistPct  = (putWall  != null && price > 0) ? (price - putWall)  / price * 100 : null;
            Double callDistPct = (callWall != null && price > 0) ? (callWall - price)  / price * 100 : null;

            // IV rank: (current - min) / (max - min) across all stored snapshots for this symbol
            Double ivRank = computeIvRank(symbol, latest.getAtmIv());

            // Hit rate: only expose if sample meets minimum
            SymbolHitRate hr = hitRateMap.get(symbol);
            Double hitRate = null;
            Double avgPnl  = null;
            Long   hrTotal = null;
            if (hr != null && hr.getTotal() != null && hr.getTotal() >= HIT_RATE_MIN_SAMPLE) {
                hrTotal  = hr.getTotal();
                hitRate  = hr.getWins() != null ? (double) hr.getWins() / hr.getTotal() : null;
                avgPnl   = hr.getAvgPnl();
            }

            results.add(new SymbolSummary(
                    symbol, price, latest.getExpDate(),
                    putWall, callWall, maxPain,
                    putDistPct, callDistPct,
                    stabilityScore,
                    trend.putWallDelta(), trend.callWallDelta(),
                    netGex, latest.getAtmIv(), ivRank,
                    hitRate, avgPnl, hrTotal,
                    latest.getCapturedAt()
            ));
        }

        results.sort((a, b) -> a.symbol().compareTo(b.symbol()));
        return new SummaryResponse(nextMonthlyStr, results);
    }

    // ----------------------------------------------------------------
    // History — wall drift time series for a symbol (monthly exp only)
    // ----------------------------------------------------------------

    public List<WallHistoryPoint> getHistory(String symbol, int days) {
        String  nextMonthlyStr = ExpirationsHelper.findNextMonthlyExpiration().toString();
        Instant since          = Instant.now().minus(days, ChronoUnit.DAYS);

        List<GexProfileSnapshotEntity> snaps =
                repo.findBySymbolAndExpDateAndCapturedAtAfterOrderByCapturedAtAsc(
                        symbol, nextMonthlyStr, since);

        List<WallHistoryPoint> points = new ArrayList<>();
        for (GexProfileSnapshotEntity s : snaps) {
            points.add(new WallHistoryPoint(
                    s.getCapturedAt(), s.getCurrentPrice(),
                    s.getMaxPutStrike(), s.getMinCallStrike(), s.getMaxPainStrike()
            ));
        }
        return points;
    }

    // ----------------------------------------------------------------
    // Profile — full GEX bar chart for a symbol (monthly exp only)
    // ----------------------------------------------------------------

    public List<GexBarPoint> getProfile(String symbol) {
        String nextMonthlyStr = ExpirationsHelper.findNextMonthlyExpiration().toString();

        Optional<GexProfileSnapshotEntity> latestOpt =
                repo.findTopBySymbolAndExpDateOrderByCapturedAtDesc(symbol, nextMonthlyStr);
        if (latestOpt.isEmpty()) return List.of();

        GexProfileSnapshotEntity latest = latestOpt.get();
        List<GexBarPoint> points = new ArrayList<>();

        for (GexProfileRowEntity row : latest.getRows()) {
            if (row.getGexSigned() == null) continue;
            points.add(new GexBarPoint(row.getShortStrike(), row.getGexSigned(), row.getSide()));
        }

        points.sort((a, b) -> Double.compare(a.strike(), b.strike()));
        return points;
    }

    // ----------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------

    private WallTrend computeTrend(String symbol, String expDate, Instant since,
                                    GexProfileSnapshotEntity current) {
        List<GexProfileSnapshotEntity> recent =
                repo.findBySymbolAndExpDateAndCapturedAtAfterOrderByCapturedAtAsc(
                        symbol, expDate, since);

        if (recent.isEmpty()) return new WallTrend(null, null);

        GexProfileSnapshotEntity oldest = recent.get(0);

        Double putDelta  = null;
        Double callDelta = null;

        if (current.getMaxPutStrike()  != null && oldest.getMaxPutStrike()  != null)
            putDelta  = current.getMaxPutStrike()  - oldest.getMaxPutStrike();
        if (current.getMinCallStrike() != null && oldest.getMinCallStrike() != null)
            callDelta = current.getMinCallStrike() - oldest.getMinCallStrike();

        return new WallTrend(putDelta, callDelta);
    }

    /**
     * IV rank = (current - min) / (max - min) across all stored ATM IV readings
     * for this symbol. Returns null if current IV is unknown or there is no range.
     */
    private Double computeIvRank(String symbol, Double currentIv) {
        if (currentIv == null) return null;
        Optional<Double> minOpt = repo.findMinAtmIv(symbol);
        Optional<Double> maxOpt = repo.findMaxAtmIv(symbol);
        if (minOpt.isEmpty() || maxOpt.isEmpty()) return null;
        double min = minOpt.get();
        double max = maxOpt.get();
        if (max <= min) return null;
        return Math.min(1.0, Math.max(0.0, (currentIv - min) / (max - min)));
    }

    private double computeNetGex(GexProfileSnapshotEntity snap) {
        return snap.getRows().stream()
                .filter(r -> r.getGexSigned() != null)
                .mapToDouble(GexProfileRowEntity::getGexSigned)
                .sum();
    }

    // ----------------------------------------------------------------
    // Response types
    // ----------------------------------------------------------------

    public record SummaryResponse(
            String targetExpDate,       // "2026-05-15" — the monthly all cards are based on
            List<SymbolSummary> symbols
    ) {}

    public record SymbolSummary(
            String symbol,
            double currentPrice,
            String expDate,
            Double putWall,
            Double callWall,
            Double maxPain,
            Double putDistPct,
            Double callDistPct,
            double stabilityScore,
            Double putWallDelta24h,
            Double callWallDelta24h,
            double netGex,
            Double atmIv,           // current ATM implied volatility (0..1 scale, e.g. 0.28 = 28%)
            Double ivRank,          // 0..1; null until enough history exists
            Double hitRate,         // 0..1 win rate from shadow trades; null if < 5 samples
            Double avgPnlPct,       // average final P&L % from resolved shadow trades
            Long   hitRateSamples,  // number of trades behind hitRate
            Instant lastUpdated
    ) {}

    public record WallHistoryPoint(
            Instant capturedAt,
            double currentPrice,
            Double putWall,
            Double callWall,
            Double maxPain
    ) {}

    public record GexBarPoint(
            double strike,
            double gexSigned,
            String side
    ) {}

    private record WallTrend(Double putWallDelta, Double callWallDelta) {}
}
