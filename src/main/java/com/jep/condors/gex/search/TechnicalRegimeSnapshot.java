package com.jep.condors.gex.search;

public record TechnicalRegimeSnapshot(
        String smaRegime,   // ABOVE | PULLBACK | BELOW | RECOVERY | FLAT | UNKNOWN
        String rsiBucket,   // OVERSOLD | NEUTRAL | OVERBOUGHT | UNKNOWN
        String ivrBucket,   // LOW | MID | HIGH | UNKNOWN
        String atrBucket,   // LOW | MID | HIGH | UNKNOWN
        String macdBucket,  // BULLISH | FLAT | BEARISH
        String adxBucket,   // WEAK | MODERATE | STRONG
        // raw values at decision time
        double underlyingPrice,
        double sma30,
        double sma50,
        double sma200,
        double atr14,       // raw 14-day ATR; NaN when unavailable
        double macdHist,    // MACD histogram value; NaN when unavailable
        double adx14,       // ADX(14); NaN when unavailable
        boolean dataWarning // true when Tradier returned no OHLC data for this symbol
) {}

