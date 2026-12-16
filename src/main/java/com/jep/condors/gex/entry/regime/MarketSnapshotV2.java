package com.jep.condors.gex.entry.regime;

import java.time.LocalDate;

/**
 * MarketSnapshotV2
 *
 * A clean market-wide snapshot used for regime gating.
 *
 * Design goals:
 * - Small, stable, easy to log/inspect
 * - Captures breadth + vol premium in a structured way
 * - Keeps GEX inputs aligned to the SAME expiration as SearchSpreadsWithGex
 */
public record MarketSnapshotV2(
        LocalDate asOfDate,

        // -----------------------------
        // Prices / technicals (daily)
        // -----------------------------
        Double spyPrice,
        Double spySma30,
        Double spySma200,
        Double spyAtr14,

        Double qqqPrice,
        Double qqqSma30,
        Double qqqSma200,

        Double iwmPrice,
        Double iwmSma30,
        Double iwmSma200,

        // -----------------------------
        // Breadth (0..1)
        // -----------------------------
        Double breadthAboveSma200Pct,   // fraction of {SPY,QQQ,IWM} with price > SMA200
        Double breadthUptrendPct,       // fraction with SMA30 > SMA200 (and valid inputs)

        // -----------------------------
        // Volatility state
        // -----------------------------
        Double vixSpot,
        Double vixThreeMonth,          // VIX3M (93-day) spot; null if unavailable
        Double vixPercentile,          // 0..1 percentile of VIX close vs recent history
        Double volPremium,             // VIX / realizedVolAnn (proxy). >1 => rich premium for sellers
        Double realizedVolAnnPct,       // proxy annualized realized vol %, from SPY ATR14/price

        // -----------------------------
        // GEX (market proxy via SPY chain)
        // -----------------------------
        Double signedTotalGex,
        Double putWallConfidence,       // 0..1
        Double callWallConfidence,      // 0..1

        // -----------------------------
        // IV skew (SPY chain, same expiration)
        // -----------------------------
        Double putCallIvSkew,           // put midIV / call midIV at ~5% OTM; >1 = put skew; null if unavailable

        // -----------------------------
        // Intraday SPY move
        // -----------------------------
        Double spyIntradayChangePct     // (last - prevclose) / prevclose; negative = down on the day; null if unavailable
) {}
