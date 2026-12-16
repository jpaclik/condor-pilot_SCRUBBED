package com.jep.condors.indicators;

import java.util.List;

public final class DmiAdx {

    public static final class Bar {
        public final double high, low, close;
        public Bar(double high, double low, double close) {
            this.high = high;
            this.low = low;
            this.close = close;
        }
    }

    public static final class Result {
        public final double plusDI;   // +DI (0..100)
        public final double minusDI;  // -DI (0..100)
        public final double adx;      // ADX (0..100)
        public Result(double plusDI, double minusDI, double adx) {
            this.plusDI = plusDI;
            this.minusDI = minusDI;
            this.adx = adx;
        }
    }

    private DmiAdx() {}

    /**
     * Wilder DMI/ADX on OHLC bars (oldest -> newest).
     * Returns the latest +DI, -DI and ADX (all scaled 0..100).
     */
    public static Result compute(List<Bar> bars, int period) {
        final int n = (bars == null) ? 0 : bars.size();
        if (n < period + 1) {
            return new Result(Double.NaN, Double.NaN, Double.NaN);
        }

        // Build arrays
        double[] high = new double[n];
        double[] low  = new double[n];
        double[] close= new double[n];
        for (int i = 0; i < n; i++) {
            Bar b = bars.get(i);
            high[i]  = b.high;
            low[i]   = b.low;
            close[i] = b.close;
        }

        // True Range and Directional Movement
        double[] tr     = new double[n];
        double[] plusDM = new double[n];
        double[] minusDM= new double[n];

        tr[0] = high[0] - low[0];
        for (int i = 1; i < n; i++) {
            double upMove   = high[i] - high[i - 1];
            double downMove = low[i - 1] - low[i];

            plusDM[i]  = (upMove > 0 && upMove > downMove) ? upMove : 0.0;
            minusDM[i] = (downMove > 0 && downMove > upMove) ? downMove : 0.0;

            double range1 = high[i] - low[i];
            double range2 = Math.abs(high[i] - close[i - 1]);
            double range3 = Math.abs(low[i]  - close[i - 1]);
            tr[i] = Math.max(range1, Math.max(range2, range3));
        }

        // Wilder smoothing seeds (sums over the first 'period' entries)
        double smTR = 0.0, smPlusDM = 0.0, smMinusDM = 0.0;
        for (int i = 1; i <= period; i++) {
            smTR     += tr[i];
            smPlusDM += plusDM[i];
            smMinusDM+= minusDM[i];
        }

        // Arrays for DX and final DI (we only need the running value but DX seed needs a block)
        double[] dx = new double[n];

        // First DI & DX at index 'period'
        double plusDI  = 100.0 * (smPlusDM / smTR);
        double minusDI = 100.0 * (smMinusDM / smTR);
        double denomDI = plusDI + minusDI;
        dx[period] = (denomDI == 0.0) ? 0.0 : 100.0 * Math.abs(plusDI - minusDI) / denomDI;

        // Continue smoothing TR and DMs, compute DI/DX for each bar
        for (int i = period + 1; i < n; i++) {
            smTR      = smTR      - (smTR / period)      + tr[i];
            smPlusDM  = smPlusDM  - (smPlusDM / period)  + plusDM[i];
            smMinusDM = smMinusDM - (smMinusDM / period) + minusDM[i];

            plusDI  = 100.0 * (smPlusDM / smTR);
            minusDI = 100.0 * (smMinusDM / smTR);
            denomDI = plusDI + minusDI;
            dx[i]   = (denomDI == 0.0) ? 0.0 : 100.0 * Math.abs(plusDI - minusDI) / denomDI;
        }

        // Seed ADX as the average of the first 'period' DX values (period..2*period-1)
        double adx;
        if (n >= (2 * period + 1)) {
            double sumDX = 0.0;
            for (int i = period; i < (2 * period); i++) sumDX += dx[i];
            adx = sumDX / period;

            // Wilder smoothing of ADX forward
            for (int i = 2 * period; i < n; i++) {
                adx = ((adx * (period - 1)) + dx[i]) / period;
            }
        } else {
            // If not enough bars to seed properly, fall back to latest DX
            adx = dx[n - 1];
        }

        // Latest DI values (already computed in the loop)
        plusDI  = 100.0 * (smPlusDM / smTR);
        minusDI = 100.0 * (smMinusDM / smTR);

        return new Result(plusDI, minusDI, adx);
    }

    /** Convenience: period = 14 */
    public static Result compute(List<Bar> bars) {
        return compute(bars, 14);
    }
}
