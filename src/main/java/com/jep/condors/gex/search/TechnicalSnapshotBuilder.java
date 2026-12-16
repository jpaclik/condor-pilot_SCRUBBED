package com.jep.condors.gex.search;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.jep.condors.indicators.UnderlyingTechnicalService;
import com.jep.condors.indicators.UnderlyingTechnicalService.TechnicalIndicators;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TechnicalSnapshotBuilder {

    private final UnderlyingTechnicalService technicals;

    /** Flat threshold: SMA30 and SMA200 within 0.5% of each other */
    private static final double SMA_FLAT_PCT = 0.005;

    /** MACD histogram thresholds matching PositionTypeRecommender */
    private static final double MACD_HIST_FLAT = 0.05;

    /** ADX thresholds: standard market convention */
    private static final double ADX_WEAK     = 18.0;
    private static final double ADX_STRONG   = 25.0;

    public TechnicalRegimeSnapshot build(
            String symbol,
            double spot,
            double ivRank
    ) {
        TechnicalIndicators ti = technicals.getTechnicalIndicators(
                symbol,
                LocalDate.now().minusDays(300),
                LocalDate.now()
        );

        return buildSnapshot(spot, ivRank, ti);
    }

    private TechnicalRegimeSnapshot buildSnapshot(
            double price,
            double ivRank,
            TechnicalIndicators ti
    ) {
        // ── SMA regime (enhanced with SMA50) ──────────────────────────────────
        String smaRegime;
        double sma30  = ti.getSma30();
        double sma50  = ti.getSma50();
        double sma200 = ti.getSma200();

        if (!Double.isFinite(sma30) || !Double.isFinite(sma200)) {
            smaRegime = "UNKNOWN";
        } else if (Math.abs(sma30 - sma200) / price < SMA_FLAT_PCT) {
            smaRegime = "FLAT";
        } else if (sma30 > sma200) {
            // Long-term uptrend: distinguish clean uptrend from pullback
            boolean sma50valid = Double.isFinite(sma50) && sma50 > 0;
            smaRegime = (sma50valid && price < sma50) ? "PULLBACK" : "ABOVE";
        } else {
            // Long-term downtrend: distinguish confirmed downtrend from recovery
            boolean sma50valid = Double.isFinite(sma50) && sma50 > 0;
            smaRegime = (sma50valid && price > sma50) ? "RECOVERY" : "BELOW";
        }

        // ── RSI bucket ───────────────────────────────────────────────────────
        double rsi = ti.getRsi14();
        String rsiBucket;
        if (!Double.isFinite(rsi))    rsiBucket = "UNKNOWN";
        else if (rsi < 30.0)          rsiBucket = "OVERSOLD";
        else if (rsi > 70.0)          rsiBucket = "OVERBOUGHT";
        else                          rsiBucket = "NEUTRAL";

        // ── IVR bucket ───────────────────────────────────────────────────────
        String ivrBucket;
        if (!Double.isFinite(ivRank)) ivrBucket = "UNKNOWN";
        else if (ivRank < 30.0)       ivrBucket = "LOW";
        else if (ivRank > 60.0)       ivrBucket = "HIGH";
        else                          ivrBucket = "MID";

        // ── ATR bucket ───────────────────────────────────────────────────────
        double atr14   = ti.getAtr14();
        double atrPct  = price > 0 ? atr14 / price : Double.NaN;
        String atrBucket;
        if (!Double.isFinite(atrPct)) atrBucket = "UNKNOWN";
        else if (atrPct < 0.01)       atrBucket = "LOW";
        else if (atrPct > 0.03)       atrBucket = "HIGH";
        else                          atrBucket = "MID";

        // ── MACD bucket ───────────────────────────────────────────────────────
        double macdHist = ti.getMacdHist();
        String macdBucket;
        if (!Double.isFinite(macdHist))          macdBucket = "FLAT";
        else if (macdHist >  MACD_HIST_FLAT)     macdBucket = "BULLISH";
        else if (macdHist < -MACD_HIST_FLAT)     macdBucket = "BEARISH";
        else                                     macdBucket = "FLAT";

        // ── ADX bucket ────────────────────────────────────────────────────────
        double adx14 = ti.getAdx14();
        String adxBucket;
        if (!Double.isFinite(adx14))     adxBucket = "MODERATE";   // safe default
        else if (adx14 < ADX_WEAK)       adxBucket = "WEAK";
        else if (adx14 >= ADX_STRONG)    adxBucket = "STRONG";
        else                             adxBucket = "MODERATE";

        return new TechnicalRegimeSnapshot(
                smaRegime,
                rsiBucket,
                ivrBucket,
                atrBucket,
                macdBucket,
                adxBucket,
                price,
                sma30,
                Double.isFinite(sma50) ? sma50 : Double.NaN,
                sma200,
                Double.isFinite(atr14) ? atr14 : Double.NaN,
                Double.isFinite(macdHist) ? macdHist : Double.NaN,
                Double.isFinite(adx14)    ? adx14    : Double.NaN,
                ti.isDataWarning()
        );
    }
}
