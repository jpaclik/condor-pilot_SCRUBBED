package com.jep.condors.gex.entry.regime;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.gex.data.GexContext;
import com.jep.condors.gex.search.GexAnalysisService;
import com.jep.condors.indicators.UnderlyingTechnicalService;
import com.jep.condors.indicators.UnderlyingTechnicalService.TechnicalIndicators;
import com.jep.tw.shared.data.tradier.DayQuote;
import com.jep.tw.shared.data.tradier.OptionChainsResponse;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;
import com.jep.tw.shared.service.tradier.marketdata.HistoricalQuoteService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * MarketRegimeService
 *
 * The ONLY class that knows how to build MarketSnapshotV2:
 * - SPY/QQQ/IWM technicals (UnderlyingTechnicalService)
 * - SPY GEX + wall confidence (GexAnalysisService) using the SAME expiration passed in SearchSpreadsWithGex
 * - VIX spot quote (GetQuotes)
 * - VIX percentile (HistoricalQuoteService)
 * - Vol premium (VIX / realizedVolAnnProxy from SPY ATR14)
 *
 * Then hands snapshot to MarketRegimeGateV2 (pure) and returns the decision.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MarketRegimeService {

    private static final String SPY = "SPY";
    private static final String QQQ = "QQQ";
    private static final String IWM = "IWM";
    private static final String VIX = "VIX";
    private static final String VIX3M = "VIX3M";

    private static final int VIX_LOOKBACK_TRADING_DAYS = 252;
    private static final int VIX_LOOKBACK_CALENDAR_DAYS_BUFFER = 420; // enough to cover ~252 trading days

    private final UnderlyingTechnicalService underlyingTechnicalService;
    private final HistoricalQuoteService historicalQuoteService;
    private final GetQuotes getQuotes;

    private final CachedOptionChainService cachedOptionChainService;
    private final GexAnalysisService gexAnalysisService;

    private final MarketRegimeGateV2 gate;

    public record VixLevel(double spot, String bucket, Double vix3m) {}

    /**
     * Returns the current VIX spot price and its 1-year percentile bucket for display.
     * Returns null if the quote is unavailable.
     */
    public VixLevel getVixLevel() {
        Double spot = fetchLast(VIX);
        if (spot == null) return null;
        Double percentile = computeVixPercentile(LocalDate.now(), spot);
        String bucket = com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity.toVixBucket(percentile);
        Double vix3m = fetchLast(VIX3M);
        return new VixLevel(spot, bucket != null ? bucket : "—", vix3m);
    }

    /**
     * Convenience: build snapshot from live inputs (quotes/technicals/GEX) and evaluate.
     *
     * IMPORTANT:
     *  - expirationDate should be the SAME expiration currently being scanned by SearchSpreadsWithGex
     *    so your market GEX proxy is aligned to the chain you’re trading.
     */
    public MarketRegimeGateV2.MarketRegimeDecision getMarketRegimeDecision(
            String expirationDate,
            MarketRegimeConfig config) {

        MarketSnapshotV2 snapshot = buildSnapshot(expirationDate);

        return getMarketRegimeDecision(snapshot, config);
    }

    /**
     * Evaluate a provided snapshot using the supplied regime configuration.
     */
    public MarketRegimeGateV2.MarketRegimeDecision getMarketRegimeDecision(
            MarketSnapshotV2 snapshot,
            MarketRegimeConfig config) {

        MarketRegimeGateV2.MarketRegimeDecision decision =
                gate.evaluate(snapshot, config);

        log.info(
            "MARKET_REGIME {} allowPut={} allowCall={} allowIC={} reasons={}",
            decision.regimeLabel(),
            decision.allowPutSpreads(),
            decision.allowCallSpreads(),
            decision.allowIronCondors(),
            decision.reasons()
        );

        return decision;
    }
    
    // ============================================================
    // Snapshot build
    // ============================================================

    private MarketSnapshotV2 buildSnapshot(String expirationDate) {
        LocalDate today = LocalDate.now();

        // --- Prices ---
        Double spyPrice = fetchLast(SPY);
        Double qqqPrice = fetchLast(QQQ);
        Double iwmPrice = fetchLast(IWM);

        // --- Technicals ---
        TechnicalIndicators spyTi = fetchTechnicals(SPY);
        TechnicalIndicators qqqTi = fetchTechnicals(QQQ);
        TechnicalIndicators iwmTi = fetchTechnicals(IWM);

        Double spySma30 = safe(spyTi != null ? spyTi.getSma30() : Double.NaN);
        Double spySma200 = safe(spyTi != null ? spyTi.getSma200() : Double.NaN);
        Double spyAtr14 = safe(spyTi != null ? spyTi.getAtr14() : Double.NaN);

        Double qqqSma30 = safe(qqqTi != null ? qqqTi.getSma30() : Double.NaN);
        Double qqqSma200 = safe(qqqTi != null ? qqqTi.getSma200() : Double.NaN);

        Double iwmSma30 = safe(iwmTi != null ? iwmTi.getSma30() : Double.NaN);
        Double iwmSma200 = safe(iwmTi != null ? iwmTi.getSma200() : Double.NaN);

        // --- Breadth ---
        Breadth breadth = computeBreadth(
                spyPrice, spySma200, spySma30,
                qqqPrice, qqqSma200, qqqSma30,
                iwmPrice, iwmSma200, iwmSma30
        );

        // --- VIX spot + percentile + term structure ---
        Double vixSpot = fetchLast(VIX);
        Double vix3mSpot = fetchLast(VIX3M);
        Double vixPercentile = computeVixPercentile(today, vixSpot);

        // --- Realized vol proxy + vol premium ---
        Double realizedVolAnnPct = computeRealizedVolAnnPct(spyPrice, spyAtr14);
        Double volPremium = computeVolPremium(vixSpot, realizedVolAnnPct);

        // --- SPY intraday change ---
        Double spyIntradayChangePct = fetchIntradayChangePct(SPY);
        log.debug("MARKET_REGIME SPY intraday change: {}%",
                spyIntradayChangePct != null ? String.format("%.2f", spyIntradayChangePct * 100) : "n/a");

        // --- SPY GEX proxy using nearest monthly expiration ---
        // Always use the nearest standard monthly (3rd Friday) expiration as the
        // SPY GEX proxy regardless of what expiration is being searched. Monthly chains
        // concentrate the real market-maker hedging pressure and provide a more stable
        // macro signal. Weekly chains have sparse OI and produce unreliably weak GEX,
        // causing the regime gate to block weekly searches even when market conditions
        // are acceptable. Per-symbol GEX for the actual searched expiration is still
        // evaluated independently in Stage 4.
        String monthlyExp = nearestMonthlyExpiration(today).toString();
        log.debug("MARKET_REGIME SPY GEX proxy: searched={} monthlyProxy={}", expirationDate, monthlyExp);
        GexPack gex = fetchSpyGex(monthlyExp, spyPrice);

        return new MarketSnapshotV2(
                today,

                spyPrice,
                spySma30,
                spySma200,
                spyAtr14,

                qqqPrice,
                qqqSma30,
                qqqSma200,

                iwmPrice,
                iwmSma30,
                iwmSma200,

                breadth.aboveSma200Pct,
                breadth.uptrendPct,

                vixSpot,
                vix3mSpot,
                vixPercentile,
                volPremium,
                realizedVolAnnPct,

                gex.signedTotalGex,
                gex.putWallConfidence,
                gex.callWallConfidence,

                gex.ivSkew,
                spyIntradayChangePct
        );
    }

    private TechnicalIndicators fetchTechnicals(String symbol) {
        try {
            return underlyingTechnicalService.getTechnicalIndicators(symbol);
        } catch (Exception e) {
            log.warn("Failed to fetch technicals for {}: {}", symbol, e.getMessage());
            return null;
        }
    }

    private Double fetchLast(String symbol) {
        try {
            Quote q = getQuotes.getSingleQuote(symbol);
            if (q == null) {
                return null;
            }
            double last = q.getLast();
            if (!Double.isFinite(last) || last <= 0.0) {
                return null;
            }
            return last;
        } catch (Exception e) {
            log.warn("Failed to fetch quote for {}: {}", symbol, e.getMessage());
            return null;
        }
    }

    private Double fetchIntradayChangePct(String symbol) {
        try {
            Quote q = getQuotes.getSingleQuote(symbol);
            if (q == null) return null;
            double last = q.getLast();
            double prev = q.getPrevclose();
            if (!Double.isFinite(last) || !Double.isFinite(prev) || prev <= 0.0 || last <= 0.0) return null;
            return (last - prev) / prev;
        } catch (Exception e) {
            log.warn("Failed to fetch intraday change for {}: {}", symbol, e.getMessage());
            return null;
        }
    }

    private GexPack fetchSpyGex(String expirationDate, Double spyPrice) {
        if (spyPrice == null || !Double.isFinite(spyPrice) || spyPrice <= 0.0) {
            return GexPack.empty();
        }
        if (expirationDate == null || expirationDate.isBlank()) {
            return GexPack.empty();
        }

        try {
            OptionChainsResponse chains = cachedOptionChainService.getOptionChains(SPY, expirationDate);
            if (chains == null || chains.getOptions() == null || chains.getOptions().getOption() == null) {
                return GexPack.empty();
            }

            GexContext g = gexAnalysisService.analyze(SPY, chains, spyPrice.doubleValue());
            if (g == null) {
                return GexPack.empty();
            }

            Double ivSkew = computeIvSkew(chains.getOptions().getOption(), spyPrice);

            return new GexPack(
                    g.signedTotalGex(),
                    g.putWallConfidence(),
                    g.callWallConfidence(),
                    ivSkew
            );
        } catch (Exception e) {
            log.warn("Failed to compute SPY GEX for exp {}: {}", expirationDate, e.getMessage());
            return GexPack.empty();
        }
    }

    /**
     * Computes put/call IV skew as putMidIv / callMidIv at ~5% OTM on each side.
     * Returns null if either side has no valid IV.
     */
    private static final double SKEW_OTM_TARGET = 0.05;

    private Double computeIvSkew(List<com.jep.tw.shared.data.tradier.Option> options, double spyPrice) {
        if (options == null || options.isEmpty()) return null;

        double putTargetStrike  = spyPrice * (1.0 - SKEW_OTM_TARGET);
        double callTargetStrike = spyPrice * (1.0 + SKEW_OTM_TARGET);

        com.jep.tw.shared.data.tradier.Option bestPut  = null;
        com.jep.tw.shared.data.tradier.Option bestCall = null;
        double bestPutDist  = Double.MAX_VALUE;
        double bestCallDist = Double.MAX_VALUE;

        for (com.jep.tw.shared.data.tradier.Option opt : options) {
            if (opt.getGreeks() == null || opt.getGreeks().getMidIv() <= 0f) continue;
            double dist;
            if (!opt.isCall()) {
                dist = Math.abs(opt.getStrike() - putTargetStrike);
                if (dist < bestPutDist) { bestPutDist = dist; bestPut = opt; }
            } else {
                dist = Math.abs(opt.getStrike() - callTargetStrike);
                if (dist < bestCallDist) { bestCallDist = dist; bestCall = opt; }
            }
        }

        if (bestPut == null || bestCall == null) return null;

        double ratio = bestPut.getGreeks().getMidIv() / (double) bestCall.getGreeks().getMidIv();
        if (!Double.isFinite(ratio) || ratio <= 0.0) return null;

        log.debug("SPY IV skew: put@{} iv={} / call@{} iv={} → ratio={}",
                bestPut.getStrike(), bestPut.getGreeks().getMidIv(),
                bestCall.getStrike(), bestCall.getGreeks().getMidIv(),
                String.format("%.3f", ratio));

        return ratio;
    }

    // ============================================================
    // VIX percentile
    // ============================================================

    private Double computeVixPercentile(LocalDate today, Double vixSpot) {
        if (vixSpot == null || !Double.isFinite(vixSpot) || vixSpot <= 0.0) {
            return null;
        }

        LocalDate start = today.minusDays(VIX_LOOKBACK_CALENDAR_DAYS_BUFFER);

        List<DayQuote> bars;
        try {
            bars = historicalQuoteService.getMultiDayQuotes(VIX, start.toString(), today.toString());
        } catch (Exception e) {
            log.warn("Failed to fetch VIX history for percentile: {}", e.getMessage());
            return null;
        }

        if (bars == null || bars.size() < 40) {
            return null;
        }

        // Take last ~252 trading days (or fewer if not available)
        int n = Math.min(VIX_LOOKBACK_TRADING_DAYS, bars.size());

        List<Double> closes = new ArrayList<>(n);
        for (int i = bars.size() - n; i < bars.size(); i++) {
            DayQuote dq = bars.get(i);
            double c = dq.getClose();
            if (Double.isFinite(c) && c > 0.0) {
                closes.add(c);
            }
        }

        if (closes.size() < 40) {
            return null;
        }

        // Percentile rank of current vixSpot relative to closes (strictly below)
        int countLe = 0;
        for (double c : closes) {
            if (c < vixSpot) {
                countLe++;
            }
        }

        double p = (double) countLe / (double) closes.size();
        if (!Double.isFinite(p)) {
            return null;
        }
        if (p < 0.0) {
            p = 0.0;
        }
        if (p > 1.0) {
            p = 1.0;
        }
        return p;
    }

    // ============================================================
    // Vol premium proxy
    // ============================================================

    private Double computeRealizedVolAnnPct(Double price, Double atr14) {
        if (price == null || atr14 == null) {
            return null;
        }
        if (!Double.isFinite(price) || !Double.isFinite(atr14) || price <= 0.0 || atr14 <= 0.0) {
            return null;
        }

        // Proxy: daily ATR as daily volatility; annualize by sqrt(252)
        double dailyVol = atr14 / price; // fraction
        double annVol = dailyVol * Math.sqrt(252.0);
        double annPct = annVol * 100.0;

        if (!Double.isFinite(annPct) || annPct <= 0.0) {
            return null;
        }
        return annPct;
    }

    private Double computeVolPremium(Double vixSpot, Double realizedVolAnnPct) {
        if (vixSpot == null || realizedVolAnnPct == null) {
            return null;
        }
        if (!Double.isFinite(vixSpot) || !Double.isFinite(realizedVolAnnPct) || vixSpot <= 0.0 || realizedVolAnnPct <= 0.0) {
            return null;
        }
        double premium = vixSpot / realizedVolAnnPct;
        if (!Double.isFinite(premium) || premium <= 0.0) {
            return null;
        }
        return premium;
    }

    // ============================================================
    // Breadth
    // ============================================================

    private Breadth computeBreadth(
            Double spyPrice, Double spySma200, Double spySma30,
            Double qqqPrice, Double qqqSma200, Double qqqSma30,
            Double iwmPrice, Double iwmSma200, Double iwmSma30
    ) {
        int validAbove = 0;
        int validUptrend = 0;
        int above200 = 0;
        int uptrend = 0;

        validAbove   += countIfValid(spyPrice, spySma200);
        validUptrend += countIfValid(spySma30, spySma200);
        if (isAbove(spyPrice, spySma200))    above200++;
        if (isUptrend(spySma30, spySma200))  uptrend++;

        validAbove   += countIfValid(qqqPrice, qqqSma200);
        validUptrend += countIfValid(qqqSma30, qqqSma200);
        if (isAbove(qqqPrice, qqqSma200))    above200++;
        if (isUptrend(qqqSma30, qqqSma200))  uptrend++;

        validAbove   += countIfValid(iwmPrice, iwmSma200);
        validUptrend += countIfValid(iwmSma30, iwmSma200);
        if (isAbove(iwmPrice, iwmSma200))    above200++;
        if (isUptrend(iwmSma30, iwmSma200))  uptrend++;

        Double abovePct   = validAbove   > 0 ? (double) above200  / validAbove   : null;
        Double uptrendPct = validUptrend > 0 ? (double) uptrend   / validUptrend : null;

        return new Breadth(abovePct, uptrendPct);
    }

    private int countIfValid(Double price, Double sma200) {
        if (price == null || sma200 == null) {
            return 0;
        }
        if (!Double.isFinite(price) || !Double.isFinite(sma200) || price <= 0.0 || sma200 <= 0.0) {
            return 0;
        }
        return 1;
    }

    private boolean isAbove(Double price, Double sma200) {
        if (countIfValid(price, sma200) == 0) {
            return false;
        }
        return price > sma200;
    }

    private boolean isUptrend(Double sma30, Double sma200) {
        if (sma30 == null || sma200 == null) {
            return false;
        }
        if (!Double.isFinite(sma30) || !Double.isFinite(sma200) || sma30 <= 0.0 || sma200 <= 0.0) {
            return false;
        }
        return sma30 > sma200;
    }

    // ============================================================
    // Small helpers
    // ============================================================

    private Double safe(double v) {
        if (!Double.isFinite(v)) {
            return null;
        }
        return v;
    }

    private record Breadth(Double aboveSma200Pct, Double uptrendPct) {}

    private record GexPack(Double signedTotalGex, Double putWallConfidence, Double callWallConfidence, Double ivSkew) {
        static GexPack empty() {
            return new GexPack(0.0, 0.0, 0.0, null);
        }
    }

    // ============================================================
    // Monthly expiration helpers
    // ============================================================

    /**
     * Returns the nearest upcoming standard monthly options expiration (3rd Friday
     * of the month). If the current month's 3rd Friday has already passed, returns
     * next month's.
     */
    private LocalDate nearestMonthlyExpiration(LocalDate today) {
        LocalDate thisMonthExp = thirdFriday(today.getYear(), today.getMonth());
        if (!thisMonthExp.isBefore(today)) {
            return thisMonthExp;
        }
        LocalDate next = today.plusMonths(1);
        return thirdFriday(next.getYear(), next.getMonth());
    }

    /** Returns the 3rd Friday of the given year/month. */
    private LocalDate thirdFriday(int year, Month month) {
        LocalDate firstDay = LocalDate.of(year, month, 1);
        LocalDate firstFriday = firstDay.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY));
        return firstFriday.plusWeeks(2);
    }
}
