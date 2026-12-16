package com.jep.condors.gex.ivr;

import java.util.Collection;
import java.util.List;

/**
 * Classifies the broad IVR environment from a collection of per-symbol IVR values
 * (0–1 normalized scale, as stored in SearchLedger.ivrBySymbol).
 *
 * Thresholds mirror TechnicalSnapshotBuilder scaled to 0–1:
 *   LOW  < 0.30   (below 30th percentile)
 *   MID  0.30–0.60
 *   HIGH > 0.60
 */
public class IvrEnvironmentClassifier {

    public static final double LOW_THRESHOLD  = 0.30;
    public static final double HIGH_THRESHOLD = 0.60;

    public record IvrEnvironment(String bucket, double median, int symbolCount) {
        public boolean isLow()     { return "LOW".equals(bucket);     }
        public boolean isMid()     { return "MID".equals(bucket);     }
        public boolean isHigh()    { return "HIGH".equals(bucket);    }
        public boolean isUnknown() { return "UNKNOWN".equals(bucket); }
    }

    /** Computes the median IVR and classifies the environment. */
    public static IvrEnvironment classify(Collection<Double> ivrValues) {
        List<Double> sorted = ivrValues.stream()
                .filter(v -> v != null && Double.isFinite(v) && v >= 0.0)
                .sorted()
                .toList();

        if (sorted.isEmpty()) {
            return new IvrEnvironment("UNKNOWN", Double.NaN, 0);
        }

        int n = sorted.size();
        double median = (n % 2 == 0)
                ? (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0
                : sorted.get(n / 2);

        String bucket;
        if      (median < LOW_THRESHOLD)  bucket = "LOW";
        else if (median > HIGH_THRESHOLD) bucket = "HIGH";
        else                              bucket = "MID";

        return new IvrEnvironment(bucket, median, n);
    }

    private IvrEnvironmentClassifier() {}
}
