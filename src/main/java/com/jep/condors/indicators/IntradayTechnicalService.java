package com.jep.condors.indicators;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.tradier.IntradayTickResults;
import com.jep.tw.shared.data.tradier.IntradayTimeSalesResponse;
import com.jep.tw.shared.service.tradier.marketdata.TimeAndSalesService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Intraday technicals for spread management decisions.
 * Computes: ADX/+DI/-DI (on minute bars), RSI (short), Bollinger touches & widening, ATR rising.
 *
 * Keep it minimal and deterministic; thresholds are all at the top.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IntradayTechnicalService {

    // ---------- Tunables (adjust in one place) ----------
    private static final int    RSI_PERIOD           = 14;     // TradingView standard
    private static final int    BB_PERIOD            = 20;    // standard
    private static final double BB_K                 = 2.0;   // standard 2σ bands
    private static final int    ADX_PERIOD           = 14;    // standard Wilder
    private static final int    ATR_PERIOD           = 14;    // for intraday ATR
    private static final int    TOUCH_LOOKBACK_BARS  = 3;     // consider "recent" touches
    private static final int    WIDENING_WINDOW      = 10;    // compare band width avg over last N vs prior N
    private static final double WIDENING_RATIO       = 1.15;  // >15% wider considered "widening"
    private static final double ATR_RISE_RATIO       = 1.15;  // >15% ATR increase considered rising

    private final TimeAndSalesService timeAndSales;

    /**
     * Compute the intraday indicators needed by IntradaySpreadDecision.
     *
     * @param symbol           ticker
     * @param intervalMinutes  5 or 15 recommended
     * @param lookbackBars     total bars to fetch (e.g., 200 for 15m, 300-400 for 5m)
     */
    public IntradayIndicators getIntradayIndicators(String symbol, int intervalMinutes, int lookbackBars) {
        // Bars per regular trading day (6.5 hours = 390 minutes)
        final int barsPerDay = Math.max(1, 390 / intervalMinutes);

        // Minimum bars required to compute all indicators
        final int minNeeded = Math.max(
            BB_PERIOD,
            Math.max(RSI_PERIOD + 1, Math.max(ADX_PERIOD + 1, ATR_PERIOD + 1))
        );
        final int targetBars = Math.max(lookbackBars, minNeeded);

        List<IntradayTickResults> all = new ArrayList<>();

        // Pull enough recent trading days to reach targetBars
        LocalDate d = LocalDate.now();
        int daysToTry = (int) Math.ceil((double) targetBars / barsPerDay) + 6; // cushion for holidays/low-data days
        int tried = 0;
        while (all.size() < targetBars && tried < daysToTry) {
            DayOfWeek dow = d.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY) {
                IntradayTimeSalesResponse resp = timeAndSales.getTimeAndSalesMinutes(
                    symbol, d.toString(), String.valueOf(intervalMinutes)
                );
                if (resp != null && resp.getSeries() != null && resp.getSeries().getData() != null) {
                    all.addAll(resp.getSeries().getData());
                }
                tried++;
            }
            d = d.minusDays(1);
        }

        // Sort oldest -> newest and trim to newest 'targetBars'
        all.sort(Comparator.comparingLong(IntradayTickResults::getTimestamp));
        if (all.size() > targetBars) {
            all = new ArrayList<>(all.subList(all.size() - targetBars, all.size()));
        }

        IntradayIndicators ind = computeFromMinuteBars(symbol, intervalMinutes, all);

        // Helpful log line for TradingView comparison (use the last CLOSED 15m bar on TV)
        String lastTime = all.isEmpty() ? "n/a" : all.get(all.size() - 1).getTime();
        log.info(
            "INTRA TA [{}] {}m barsUsed={} (need≥{}), lastClosedBar={}, RSI14={}, ADX14={}, BB.upper={}, BB.lower={}, ATR={}, touchedU={}, touchedL={}, widening={}",
            symbol, intervalMinutes, ind.barsUsed, minNeeded, lastTime,
            Double.isNaN(ind.rsi) ? "NaN" : String.format("%.2f", ind.rsi),
            Double.isNaN(ind.adx) ? "NaN" : String.format("%.2f", ind.adx),
            Double.isNaN(ind.upperBand) ? "NaN" : String.format("%.2f", ind.upperBand),
            Double.isNaN(ind.lowerBand) ? "NaN" : String.format("%.2f", ind.lowerBand),
            Double.isNaN(ind.atr) ? "NaN" : String.format("%.2f", ind.atr),
            ind.touchedUpperBand, ind.touchedLowerBand, ind.bandsWidening
        );

        return ind;
    }
    
    // centralizes the TA computation so both pathways reuse it
    private IntradayIndicators computeFromMinuteBars(String symbol, int intervalMinutes, List<IntradayTickResults> bars) {
        if (bars == null) bars = Collections.emptyList();

        // Ensure we have ascending time order (oldest -> newest)
        if (!isAscending(bars)) {
            Collections.reverse(bars);
        }

        final int n = bars.size();
        if (n < Math.max(BB_PERIOD, Math.max(RSI_PERIOD, Math.max(ADX_PERIOD + 1, ATR_PERIOD + 1)))) {
            return IntradayIndicators.na(symbol, intervalMinutes, n);
        }

        // ----- Arrays we’ll reuse -----
        double[] close = new double[n];
        double[] high  = new double[n];
        double[] low   = new double[n];

        for (int i = 0; i < n; i++) {
            IntradayTickResults b = bars.get(i);
            high[i]  = b.getHigh();
            low[i]   = b.getLow();
            close[i] = b.getClose();
        }

        // ----- RSI (short) -----
        double rsi = computeRsi(close, RSI_PERIOD);

        // ----- Bollinger -----
        Boll bb = computeBollinger(close, BB_PERIOD, BB_K);
        boolean touchedUpper = touchedUpperBand(close, bb.upper, TOUCH_LOOKBACK_BARS);
        boolean touchedLower = touchedLowerBand(close, bb.lower, TOUCH_LOOKBACK_BARS);
        boolean bandsWidening = isBandsWidening(bb.width, WIDENING_WINDOW, WIDENING_RATIO);

        // ----- ATR rising? -----
        double[] tr = trueRangeSeries(high, low, close);
        double[] atr = wilderSmooth(tr, ATR_PERIOD);
        boolean atrRising = isRising(atr, ATR_PERIOD, ATR_RISE_RATIO);

        // ----- ADX/DMI -----
        DmiAdx.Result dmi = computeAdxFromIntradayTicks(high, low, close, ADX_PERIOD);

        // Build DTO
        IntradayIndicators out = new IntradayIndicators();
        out.symbol = symbol;
        out.intervalMinutes = intervalMinutes;
        out.barsUsed = n;

        out.adx = dmi.adx;
        out.plusDI = dmi.plusDI;
        out.minusDI = dmi.minusDI;

        out.rsi = rsi;

        out.upperBand = last(bb.upper);
        out.lowerBand = last(bb.lower);
        out.bandWidth = last(bb.width);
        out.lastClose = last(close);

        out.touchedUpperBand = touchedUpper;
        out.touchedLowerBand = touchedLower;
        out.bandsWidening = bandsWidening;

        out.atr = last(atr);
        out.atrRising = atrRising;

        out.ivRankPct = null; // optional – wire if you have intraday IVR

        return out;
    }
    

    // ================= DTO =================
    public static class IntradayIndicators {
        public String symbol;
        public int intervalMinutes;
        public int barsUsed;

        // DMI/ADX
        public double adx;
        public double plusDI;
        public double minusDI;

        // RSI
        public double rsi;

        // Bollinger
        public double upperBand;
        public double lowerBand;
        public double bandWidth;
        public boolean touchedUpperBand;
        public boolean touchedLowerBand;
        public boolean bandsWidening;

        // ATR
        public double atr;
        public boolean atrRising;

        // Price
        public double lastClose;

        // Optional (if you wire intraday IVR)
        public Double ivRankPct;

        public static IntradayIndicators na(String symbol, int interval, int bars) {
            IntradayIndicators x = new IntradayIndicators();
            x.symbol = symbol;
            x.intervalMinutes = interval;
            x.barsUsed = bars;
            x.adx = x.plusDI = x.minusDI = Double.NaN;
            x.rsi = Double.NaN;
            x.upperBand = x.lowerBand = x.bandWidth = Double.NaN;
            x.touchedUpperBand = x.touchedLowerBand = x.bandsWidening = false;
            x.atr = Double.NaN;
            x.atrRising = false;
            x.lastClose = Double.NaN;
            x.ivRankPct = null;
            return x;
        }
    }
    
    // ================= ADX on minute bars =================
    private DmiAdx.Result computeAdxFromIntradayTicks(double[] high, double[] low, double[] close, int period) {
        final int n = close.length;
        if (n < period + 1) {
            return new DmiAdx.Result(Double.NaN, Double.NaN, Double.NaN);
        }
        List<DmiAdx.Bar> bars = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            bars.add(new DmiAdx.Bar(high[i], low[i], close[i]));
        }
        return DmiAdx.compute(bars, period);
    }
    
    // ================= Bollinger =================
    private static final class Boll {
        final double[] upper, lower, width;
        Boll(double[] u, double[] l, double[] w) { this.upper = u; this.lower = l; this.width = w; }
    }

    private Boll computeBollinger(double[] close, int period, double k) {
        int n = close.length;
        double[] ma = sma(close, period);
        double[] std = rollingStd(close, ma, period);
        double[] upper = new double[n];
        double[] lower = new double[n];
        double[] width = new double[n];
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(ma[i]) || Double.isNaN(std[i])) {
                upper[i] = lower[i] = width[i] = Double.NaN;
            } else {
                upper[i] = ma[i] + k * std[i];
                lower[i] = ma[i] - k * std[i];
                width[i] = upper[i] - lower[i];
            }
        }
        return new Boll(upper, lower, width);
    }

    private boolean touchedUpperBand(double[] close, double[] upper, int recentBars) {
        int n = close.length;
        int start = Math.max(0, n - recentBars);
        for (int i = start; i < n; i++) {
            if (!Double.isNaN(upper[i]) && close[i] >= upper[i]) return true;
        }
        return false;
    }

    private boolean touchedLowerBand(double[] close, double[] lower, int recentBars) {
        int n = close.length;
        int start = Math.max(0, n - recentBars);
        for (int i = start; i < n; i++) {
            if (!Double.isNaN(lower[i]) && close[i] <= lower[i]) return true;
        }
        return false;
    }

    private boolean isBandsWidening(double[] width, int window, double ratio) {
        // Compare avg width of last 'window' bars vs the 'window' before that
        int n = width.length;
        if (n < window * 2) return false;
        double recent = avgTail(width, window, 0);
        double prior  = avgTail(width, window, window);
        return (!Double.isNaN(recent) && !Double.isNaN(prior) && prior > 0.0 && (recent / prior) >= ratio);
    }

    // ================= ATR =================
    private double[] trueRangeSeries(double[] high, double[] low, double[] close) {
        int n = close.length;
        double[] tr = new double[n];
        tr[0] = high[0] - low[0];
        for (int i = 1; i < n; i++) {
            double highLow = high[i] - low[i];
            double highClose = Math.abs(high[i] - close[i - 1]);
            double lowClose  = Math.abs(low[i]  - close[i - 1]);
            tr[i] = Math.max(highLow, Math.max(highClose, lowClose));
        }
        return tr;
    }

    private boolean isRising(double[] series, int window, double ratio) {
        int n = series.length;
        if (n < window * 2) return false;
        double recent = avgTail(series, window, 0);
        double prior  = avgTail(series, window, window);
        return (!Double.isNaN(recent) && !Double.isNaN(prior) && prior > 0.0 && (recent / prior) >= ratio);
    }

    // Wilder smoothing for ATR seed + recursion
    private double[] wilderSmooth(double[] x, int period) {
        int n = x.length;
        double[] out = new double[n];
        if (n == 0) return out;

        // seed = sum of first 'period' values
        double seed = 0.0;
        int start = Math.min(period, n);
        for (int i = 0; i < start; i++) seed += x[i];
        out[start - 1] = seed;

        // continue smoothing
        for (int i = start; i < n; i++) {
            out[i] = out[i - 1] - (out[i - 1] / period) + x[i];
        }
        // Convert to ATR by dividing by period
        for (int i = 0; i < n; i++) {
            if (i >= start - 1) out[i] = out[i] / period;
            else out[i] = Double.NaN;
        }
        return out;
    }

    // ================= RSI =================
    private double computeRsi(double[] close, int period) {
        int n = close.length;
        if (n < period + 1) return Double.NaN;

        double gain = 0.0, loss = 0.0;
        for (int i = 1; i <= period; i++) {
            double diff = close[i] - close[i - 1];
            if (diff >= 0) gain += diff; else loss -= diff;
        }
        double avgGain = gain / period;
        double avgLoss = loss / period;

        for (int i = period + 1; i < n; i++) {
            double diff = close[i] - close[i - 1];
            double g = diff > 0 ? diff : 0.0;
            double l = diff < 0 ? -diff : 0.0;
            avgGain = ((avgGain * (period - 1)) + g) / period;
            avgLoss = ((avgLoss * (period - 1)) + l) / period;
        }

        if (avgLoss == 0.0) return 100.0;
        double rs = avgGain / avgLoss;
        return 100.0 * (rs / (1.0 + rs));
    }

    // ================= Utilities =================
    private boolean isAscending(List<IntradayTickResults> bars) {
        int n = bars.size();
        if (n < 2) return true;
        long first = bars.get(0).getTimestamp();
        long last  = bars.get(n - 1).getTimestamp();
        return first <= last; // true if oldest→newest
    }

    private double[] sma(double[] x, int period) {
        int n = x.length;
        double[] out = new double[n];
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            sum += x[i];
            if (i >= period) sum -= x[i - period];
            out[i] = (i >= period - 1) ? (sum / period) : Double.NaN;
        }
        return out;
    }

    private double[] rollingStd(double[] x, double[] ma, int period) {
        int n = x.length;
        double[] out = new double[n];
        double sumSq = 0.0, sum = 0.0;
        for (int i = 0; i < n; i++) {
            sum += x[i];
            sumSq += x[i] * x[i];
            if (i >= period) {
                sum   -= x[i - period];
                sumSq -= x[i - period] * x[i - period];
            }
            if (i >= period - 1) {
                double mean = sum / period;
                double var = Math.max(0.0, (sumSq / period) - (mean * mean));
                out[i] = Math.sqrt(var);
            } else {
                out[i] = Double.NaN;
            }
        }
        return out;
    }

    private double avgTail(double[] arr, int len, int offsetFromEnd) {
        int n = arr.length;
        int end = n - offsetFromEnd;
        int start = Math.max(0, end - len);
        if (start >= end) return Double.NaN;
        double sum = 0.0; int count = 0;
        for (int i = start; i < end; i++) {
            if (!Double.isNaN(arr[i])) {
                sum += arr[i]; count++;
            }
        }
        return count == 0 ? Double.NaN : (sum / count);
    }

    private double last(double[] arr) {
        return arr.length == 0 ? Double.NaN : arr[arr.length - 1];
    }
}
