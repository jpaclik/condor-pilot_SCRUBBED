package com.jep.condors.backtest.ohlc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jep.condors.gex.search.TechnicalRegimeSnapshot;
import com.jep.condors.indicators.DmiAdx;

import lombok.RequiredArgsConstructor;

/**
 * Computes technical indicators for backtest replay dates using historical OHLC data.
 *
 * Mirrors TechnicalSnapshotBuilder (same bucketing thresholds) and UnderlyingTechnicalService
 * (same indicator algorithms: Wilder RSI, SMA, ATR, MACD EMA, ADX DMI).
 */
@Service
@RequiredArgsConstructor
public class BacktestTechnicalService {

    private static final Logger log = LoggerFactory.getLogger(BacktestTechnicalService.class);

    // Bucketing thresholds — must match TechnicalSnapshotBuilder
    private static final double ATR_LOW      = 0.01;
    private static final double ATR_HIGH     = 0.03;
    private static final double ADX_WEAK     = 18.0;
    private static final double ADX_STRONG   = 25.0;
    private static final double MACD_FLAT    = 0.05;
    private static final double SMA_FLAT_PCT = 0.005;

    private final HistoricalOhlcRepository  ohlcRepo;
    private final HistoricalAtmIvRepository atmIvRepo;

    /**
     * Builds a TechnicalRegimeSnapshot for the given symbol as of replayDate.
     * Loads all available OHLC rows up to and including replayDate.
     * Returns a neutral/warning snapshot if insufficient data.
     */
    public TechnicalRegimeSnapshot build(String symbol, LocalDate replayDate, double spot, double ivRank) {
        List<HistoricalOhlcEntity> bars =
                ohlcRepo.findBySymbolAndTradeDateLessThanEqualOrderByTradeDateAsc(symbol, replayDate);

        if (bars.size() < 30) {
            log.debug("Insufficient OHLC for symbol={} date={} ({}  bars) — using neutral snapshot",
                    symbol, replayDate, bars.size());
            return neutralSnapshot(spot, ivRank);
        }

        List<Double> closes = new ArrayList<>(bars.size());
        for (HistoricalOhlcEntity b : bars) {
            if (b.getClose() != null) closes.add(b.getClose());
        }

        double sma30  = sma(closes, 30);
        double sma50  = sma(closes, 50);
        double sma200 = sma(closes, 200);
        double rsi14  = rsiWilder(closes, 14);
        double atr14  = atr(bars, 14);
        double[] macdVals = macdLast(closes, 12, 26, 9);
        double macdHist = macdVals[2];

        List<DmiAdx.Bar> dmiAdxBars = new ArrayList<>(bars.size());
        for (HistoricalOhlcEntity b : bars) {
            if (b.getHigh() != null && b.getLow() != null && b.getClose() != null) {
                dmiAdxBars.add(new DmiAdx.Bar(b.getHigh(), b.getLow(), b.getClose()));
            }
        }
        DmiAdx.Result dmi = DmiAdx.compute(dmiAdxBars, 14);
        double adx14 = dmi.adx;

        // ── SMA regime ───────────────────────────────────────────────────────
        String smaRegime;
        if (!Double.isFinite(sma30) || !Double.isFinite(sma200)) {
            smaRegime = "UNKNOWN";
        } else if (Math.abs(sma30 - sma200) / spot < SMA_FLAT_PCT) {
            smaRegime = "FLAT";
        } else if (sma30 > sma200) {
            boolean sma50valid = Double.isFinite(sma50) && sma50 > 0;
            smaRegime = (sma50valid && spot < sma50) ? "PULLBACK" : "ABOVE";
        } else {
            boolean sma50valid = Double.isFinite(sma50) && sma50 > 0;
            smaRegime = (sma50valid && spot > sma50) ? "RECOVERY" : "BELOW";
        }

        // ── RSI bucket ───────────────────────────────────────────────────────
        String rsiBucket;
        if (!Double.isFinite(rsi14))  rsiBucket = "UNKNOWN";
        else if (rsi14 < 30.0)        rsiBucket = "OVERSOLD";
        else if (rsi14 > 70.0)        rsiBucket = "OVERBOUGHT";
        else                          rsiBucket = "NEUTRAL";

        // ── IVR bucket ───────────────────────────────────────────────────────
        String ivrBucket;
        if (!Double.isFinite(ivRank)) ivrBucket = "UNKNOWN";
        else if (ivRank < 30.0)       ivrBucket = "LOW";
        else if (ivRank > 60.0)       ivrBucket = "HIGH";
        else                          ivrBucket = "MID";

        // ── ATR bucket ───────────────────────────────────────────────────────
        double atrPct = spot > 0 ? atr14 / spot : Double.NaN;
        String atrBucket;
        if (!Double.isFinite(atrPct)) atrBucket = "UNKNOWN";
        else if (atrPct < ATR_LOW)    atrBucket = "LOW";
        else if (atrPct > ATR_HIGH)   atrBucket = "HIGH";
        else                          atrBucket = "MID";

        // ── MACD bucket ───────────────────────────────────────────────────────
        String macdBucket;
        if (!Double.isFinite(macdHist))       macdBucket = "FLAT";
        else if (macdHist >  MACD_FLAT)       macdBucket = "BULLISH";
        else if (macdHist < -MACD_FLAT)       macdBucket = "BEARISH";
        else                                  macdBucket = "FLAT";

        // ── ADX bucket ────────────────────────────────────────────────────────
        String adxBucket;
        if (!Double.isFinite(adx14))  adxBucket = "MODERATE";
        else if (adx14 < ADX_WEAK)    adxBucket = "WEAK";
        else if (adx14 >= ADX_STRONG) adxBucket = "STRONG";
        else                          adxBucket = "MODERATE";

        return new TechnicalRegimeSnapshot(
                smaRegime, rsiBucket, ivrBucket, atrBucket, macdBucket, adxBucket,
                spot,
                Double.isFinite(sma30)  ? sma30  : Double.NaN,
                Double.isFinite(sma50)  ? sma50  : Double.NaN,
                Double.isFinite(sma200) ? sma200 : Double.NaN,
                Double.isFinite(atr14)  ? atr14  : Double.NaN,
                Double.isFinite(macdHist) ? macdHist : Double.NaN,
                Double.isFinite(adx14)  ? adx14  : Double.NaN,
                false
        );
    }

    // ── Indicator algorithms (mirrors UnderlyingTechnicalService exactly) ────

    private static double sma(List<Double> values, int period) {
        if (values == null || values.size() < period) return Double.NaN;
        double sum = 0.0;
        for (int i = values.size() - period; i < values.size(); i++) sum += values.get(i);
        return sum / period;
    }

    private static double rsiWilder(List<Double> closes, int length) {
        if (closes == null) return Double.NaN;
        int end = closes.size() - 1; // exclude today's still-open bar
        if (end < length + 1) return Double.NaN;

        double avgGain = 0.0, avgLoss = 0.0;
        for (int i = 1; i <= length; i++) {
            double change = closes.get(i) - closes.get(i - 1);
            if (change > 0) avgGain += change;
            else avgLoss -= change;
        }
        avgGain /= length;
        avgLoss /= length;

        for (int i = length + 1; i < end; i++) {
            double change = closes.get(i) - closes.get(i - 1);
            double gain = Math.max(change, 0.0);
            double loss = Math.max(-change, 0.0);
            avgGain = (avgGain * (length - 1) + gain) / length;
            avgLoss = (avgLoss * (length - 1) + loss) / length;
        }

        if (avgLoss == 0.0) return 100.0;
        return 100.0 - (100.0 / (1.0 + avgGain / avgLoss));
    }

    private static double atr(List<HistoricalOhlcEntity> bars, int period) {
        if (bars == null || bars.size() < period + 1) return Double.NaN;
        double sumTR = 0.0;
        int effectivePeriod = period;
        for (int i = bars.size() - period; i < bars.size(); i++) {
            HistoricalOhlcEntity today = bars.get(i);
            HistoricalOhlcEntity prev  = bars.get(i - 1);
            if (today.getHigh() == null || today.getLow() == null || prev.getClose() == null) {
                effectivePeriod--;
                continue;
            }
            double tr = Math.max(today.getHigh() - today.getLow(),
                    Math.max(Math.abs(today.getHigh() - prev.getClose()),
                             Math.abs(today.getLow()  - prev.getClose())));
            sumTR += tr;
        }
        return effectivePeriod > 0 ? sumTR / effectivePeriod : Double.NaN;
    }

    private static double[] macdLast(List<Double> closes, int fast, int slow, int signal) {
        if (closes == null || closes.size() < Math.max(slow, signal) + 5) {
            return new double[]{Double.NaN, Double.NaN, Double.NaN};
        }
        double kFast = 2.0 / (fast + 1.0);
        double kSlow = 2.0 / (slow + 1.0);
        double kSig  = 2.0 / (signal + 1.0);

        double emaFast = smaPrefix(closes, fast);
        double emaSlow = smaPrefix(closes, slow);

        List<Double> macdSeries = new ArrayList<>(closes.size());
        for (int i = Math.max(fast, slow); i < closes.size(); i++) {
            double c = closes.get(i);
            emaFast = c * kFast + emaFast * (1.0 - kFast);
            emaSlow = c * kSlow + emaSlow * (1.0 - kSlow);
            macdSeries.add(emaFast - emaSlow);
        }
        if (macdSeries.size() < signal + 1) return new double[]{Double.NaN, Double.NaN, Double.NaN};

        double sigEma = 0.0;
        for (int j = 0; j < signal; j++) sigEma += macdSeries.get(j);
        sigEma /= signal;
        for (int j = signal; j < macdSeries.size(); j++) {
            sigEma = macdSeries.get(j) * kSig + sigEma * (1.0 - kSig);
        }
        double macd = macdSeries.get(macdSeries.size() - 1);
        return new double[]{macd, sigEma, macd - sigEma};
    }

    private static double smaPrefix(List<Double> values, int period) {
        double sum = 0.0;
        for (int i = 0; i < period; i++) sum += values.get(i);
        return sum / period;
    }

    /**
     * Computes IV rank (0–100 scale) for a symbol on replayDate using a 252-day lookback
     * against historical_atm_iv. Returns 50.0 (neutral) if fewer than 30 days of history exist.
     *
     * The 0–100 scale matches the live scoring engine: <30 = thin premium, >60 = rich premium.
     */
    public double computeIvRank(String symbol, LocalDate replayDate, double currentAtmIv) {
        if (!Double.isFinite(currentAtmIv) || currentAtmIv <= 0) return 50.0;

        LocalDate start = replayDate.minusDays(365);
        List<HistoricalAtmIvEntity> history =
                atmIvRepo.findBySymbolAndTradeDateBetweenOrderByTradeDateAsc(symbol, start, replayDate.minusDays(1));

        if (history.size() < 30) return 50.0;

        double min = Double.MAX_VALUE;
        double max = Double.MIN_VALUE;
        for (HistoricalAtmIvEntity row : history) {
            double v = row.getAtmIv();
            if (v < min) min = v;
            if (v > max) max = v;
        }

        if (max <= min) return 50.0;
        double rank = (currentAtmIv - min) / (max - min);
        return Math.max(0.0, Math.min(100.0, rank * 100.0));
    }

    // ── Neutral snapshot — used when OHLC data is insufficient ──────────────

    private static TechnicalRegimeSnapshot neutralSnapshot(double spot, double ivRank) {
        String ivrBucket = !Double.isFinite(ivRank) ? "UNKNOWN"
                         : ivRank < 30.0 ? "LOW" : ivRank > 60.0 ? "HIGH" : "MID";
        return new TechnicalRegimeSnapshot(
                "FLAT", "NEUTRAL", ivrBucket, "UNKNOWN", "FLAT", "WEAK",
                spot, Double.NaN, Double.NaN, Double.NaN,
                Double.NaN, Double.NaN, Double.NaN,
                true
        );
    }
}
