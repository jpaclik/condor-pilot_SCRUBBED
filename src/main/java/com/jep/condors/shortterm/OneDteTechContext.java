package com.jep.condors.shortterm;

import lombok.Builder;
import lombok.Value;

/**
 * Point-in-time technical and volatility snapshot captured at 1-DTE seed time.
 * All fields are nullable — a missing value means the data source was unavailable at seed time.
 */
@Value
@Builder
public class OneDteTechContext {

    /** Wilder RSI(14) on daily closes, excluding the current intraday bar. */
    Double rsi14;

    /** ATR(14) on daily bars — raw daily range in price units. */
    Double atr14;

    /** (spot − SMA50) / SMA50 × 100 — how far price is above/below the 50-day mean. */
    Double pctFromSma50;

    /** 5-trading-day return % from the last 6 daily closes. */
    Double return5dPct;

    /** MACD histogram (MACD line − signal line) — momentum direction. */
    Double macdHist;

    /** ADX(14) — trend strength (above ~25 = trending, below = ranging). */
    Double adx14;

    /** IV Rank 0–100 from Tasty market metrics. */
    Double ivRank;

    /** 30-day ATM implied volatility (fraction) from Tasty market metrics. */
    Double iv30day;

    /** VIX spot price at seed time. */
    Double vixLevel;

    /** Day of week: 1=Monday … 5=Friday. */
    Integer dayOfWeek;
}
