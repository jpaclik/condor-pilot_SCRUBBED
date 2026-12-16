package com.jep.condors.gex.backtest;

/** Pure math for the debit backtest: expiry payoff, return-on-risk, implied POP, Spearman. */
public final class DebitBacktestMath {

    private DebitBacktestMath() {}

    /** Spread intrinsic value at expiry, naturally in [0, width] for a correctly-ordered debit. */
    public static double intrinsicAtExpiry(boolean isCall, double kLong, double kShort, double underlying) {
        double longLeg  = isCall ? Math.max(underlying - kLong, 0.0)  : Math.max(kLong - underlying, 0.0);
        double shortLeg = isCall ? Math.max(underlying - kShort, 0.0) : Math.max(kShort - underlying, 0.0);
        return longLeg - shortLeg;
    }

    /** P&L per 1-lot in price units: intrinsic at expiry minus the debit paid. */
    public static double pnl(boolean isCall, double kLong, double kShort, double debit, double underlying) {
        return intrinsicAtExpiry(isCall, kLong, kShort, underlying) - debit;
    }

    /** Return on risk = pnl / debit (debit is the max loss). Zero-safe. */
    public static double returnOnRisk(double pnl, double debit) {
        return debit > 0.0 ? pnl / debit : 0.0;
    }

    /** Recover the POP the scorer used: score = POP*(RR+1) - 1  =>  POP = (score+1)/(RR+1). */
    public static double impliedPop(double score, double rr) {
        return (score + 1.0) / (rr + 1.0);
    }

    /** Spearman rank correlation with average-rank tie handling. */
    public static double spearman(double[] x, double[] y) {
        if (x.length != y.length || x.length == 0) {
            throw new IllegalArgumentException("arrays must be non-empty and equal length");
        }
        double[] rx = ranks(x);
        double[] ry = ranks(y);
        return pearson(rx, ry);
    }

    private static double[] ranks(double[] v) {
        int n = v.length;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (a, b) -> Double.compare(v[a], v[b]));
        double[] r = new double[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && v[idx[j + 1]] == v[idx[i]]) j++;
            double avgRank = (i + j) / 2.0 + 1.0; // 1-based average rank across the tie group
            for (int k = i; k <= j; k++) r[idx[k]] = avgRank;
            i = j + 1;
        }
        return r;
    }

    private static double pearson(double[] a, double[] b) {
        int n = a.length;
        double ma = 0, mb = 0;
        for (int i = 0; i < n; i++) { ma += a[i]; mb += b[i]; }
        ma /= n; mb /= n;
        double num = 0, da = 0, db = 0;
        for (int i = 0; i < n; i++) {
            double xa = a[i] - ma, xb = b[i] - mb;
            num += xa * xb; da += xa * xa; db += xb * xb;
        }
        double den = Math.sqrt(da * db);
        return den == 0.0 ? 0.0 : num / den;
    }
}
