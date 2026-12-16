package com.jep.condors.gex.defence;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Computes "structural drift" in the GEX landscape over a sliding window of snapshots.
 *
 * Goal:
 *  - Detect slow degradation (e.g., growing negative gamma below spot, widening asymmetry)
 *    that can accelerate EdgeLost severity when combined with delta/wall proximity signals.
 *
 * This class is intentionally standalone and adapter-like: callers can map from your
 * GEX profile / chart snapshot entity into {@link Snapshot}.
 */
public final class GexStructuralDriftAnalyzer {

    private GexStructuralDriftAnalyzer() {
    }

    /* ============================================================
     * Tunables (start conservative; tune with outcomes later)
     * ============================================================ */

    /**
     * Minimum snapshots needed to evaluate drift.
     * For 15-min cadence, 6 => ~75 minutes.
     */
    private static final int MIN_SNAPSHOTS = 6;

    /** Default max snapshots retained in window (caller can override via constructor if you copy this pattern). */
    private static final int MAX_WINDOW = 12;

    /**
     * Ignore far OTM strikes to reduce noise.
     * We compute bands around spot: [spot*(1-bandPct), spot*(1+bandPct)].
     */
    private static final double STRIKE_BAND_PCT = 0.18; // 18% around spot, conservative

    /**
     * Drift score thresholds (0..1). These are for the analyzer output.
     * EdgeLost integration should treat these as "modifiers", not primary exits.
     */
    private static final double DRIFT_WARN = 0.55;
    private static final double DRIFT_ACTION = 0.70;
    private static final double DRIFT_CRITICAL = 0.85;

    /**
     * Consider the dominant positive wall "migrated" if the dominant positive strike
     * shifts by at least this many strike steps within the window.
     */
    private static final int WALL_MIGRATION_STEPS = 2;

    /**
     * Convexity proxy: if negative gamma deepens and positive wall strengthens simultaneously,
     * drift is more meaningful.
     */
    private static final double CONVEXITY_CONFIRM_WEIGHT = 0.15;

    /* ============================================================
     * Public Types
     * ============================================================ */

    public enum DriftDirection {
        AGAINST_POSITION,
        FAVORABLE,
        NEUTRAL
    }

    public record Snapshot(
            Instant capturedAt,
            double spot,
            List<Double> strikes,
            List<Double> netGamma
    ) {
        public Snapshot {
            Objects.requireNonNull(capturedAt, "capturedAt");
            Objects.requireNonNull(strikes, "strikes");
            Objects.requireNonNull(netGamma, "netGamma");
            if (strikes.size() != netGamma.size()) {
                throw new IllegalArgumentException("strikes and netGamma must have same length");
            }
            if (strikes.isEmpty()) {
                throw new IllegalArgumentException("strikes must not be empty");
            }
        }
    }

    /**
     * Summary metrics for a single snapshot after preprocessing/filtering.
     */
    public record Frame(
            Instant capturedAt,
            double spot,

            // Totals (within band)
            double posAbove,   // sum of positive gamma for strikes >= spot
            double posBelow,   // sum of positive gamma for strikes < spot
            double negAbove,   // abs(sum of negative gamma for strikes >= spot)
            double negBelow,   // abs(sum of negative gamma for strikes < spot)

            // Dominant walls (within band)
            double maxPosGamma,
            double maxNegGammaAbs,
            double maxPosStrike,
            double maxNegStrike,

            // Convenience
            double asymmetry,     // (posAbove - negBelow) minus (posBelow - negAbove) is noisy; keep simple
            double netBalance     // (posAbove + posBelow) - (negAbove + negBelow)
    ) {
    }

    /**
     * Output: a single evaluation of drift over the window.
     *
     * driftScore: 0..1 (higher = more meaningful drift signal).
     * driftSlope: signed slope (negative means worsening in our chosen "edge" proxy).
     * reasons: human readable tags for logs/telemetry.
     */
    public record StructuralDrift(
            double driftScore,
            double driftSlope,
            boolean wallMigrated,
            DriftDirection direction,
            EdgeLossSeverity suggestedSeverity,
            List<String> reasons
    ) {
        public boolean isMeaningful() {
            return driftScore >= DRIFT_WARN;
        }
    }

    /* ============================================================
     * Sliding window (optional helper)
     * ============================================================ */

    /**
     * Convenience rolling window. Use if you want to feed snapshots incrementally.
     * If you already fetch last N snapshots from DB, you can just call analyze(list).
     */
    public static final class Window {
        private final int max;
        private final Deque<Snapshot> q = new ArrayDeque<>();

        public Window() {
            this(MAX_WINDOW);
        }

        public Window(int max) {
            if (max < MIN_SNAPSHOTS) {
                throw new IllegalArgumentException("max must be >= " + MIN_SNAPSHOTS);
            }
            this.max = max;
        }

        public void add(Snapshot s) {
            Objects.requireNonNull(s, "snapshot");
            q.addLast(s);
            while (q.size() > max) {
                q.removeFirst();
            }
        }

        public Optional<StructuralDrift> analyze() {
            if (q.size() < MIN_SNAPSHOTS) {
                return Optional.empty();
            }
            return Optional.of(GexStructuralDriftAnalyzer.analyze(new ArrayList<>(q)));
        }
    }

    /* ============================================================
     * Public API
     * ============================================================ */

    /**
     * Analyze a list of snapshots (any order). Internally sorts by capturedAt.
     */
    public static StructuralDrift analyze(List<Snapshot> snapshots) {
        Objects.requireNonNull(snapshots, "snapshots");

        List<Snapshot> ss = new ArrayList<>(snapshots);
        ss.sort(Comparator.comparing(Snapshot::capturedAt));

        if (ss.size() < MIN_SNAPSHOTS) {
            return new StructuralDrift(
                    0.0, 0.0, false, DriftDirection.NEUTRAL, EdgeLossSeverity.WARNING,
                    List.of("INSUFFICIENT_SNAPSHOTS")
            );
        }

        // Build frames
        List<Frame> frames = new ArrayList<>(ss.size());
        for (Snapshot s : ss) {
            frames.add(toFrame(s));
        }

        // Our primary "edge proxy" is:
        //   edgeProxy = (posAbove) - (negBelow)
        // Intuition:
        //   - posAbove: stabilizing/containment above spot
        //   - negBelow: downside acceleration potential below spot
        // Decreasing edgeProxy => structure worsening (more negative pressure below or weaker containment above).
        List<Double> edgeProxy = new ArrayList<>(frames.size());
        for (Frame f : frames) {
            edgeProxy.add(f.posAbove() - f.negBelow());
        }

        // Compute linear slope across the window (simple regression on index)
        double slope = linearSlope(edgeProxy);

        // Normalize slope into a 0..1 "drift intensity".
        // We don't know absolute units across symbols; we normalize by median magnitude of the series.
        double scale = robustScale(edgeProxy);
        double slopeNorm = (scale <= 1e-9) ? 0.0 : (slope / scale);

        // In our convention: slopeNorm < 0 means worsening.
        double worsening = clamp01(-slopeNorm);

        // Wall migration: dominant positive strike changes by >= WALL_MIGRATION_STEPS unique steps.
        boolean wallMigrated = dominantWallMigrated(frames);

        // Additional confirmations:
        //  1) negative gamma below spot increasing (trend)
        //  2) max positive wall strengthening (trend)
        double negBelowTrend = clamp01(-linearSlope(extract(frames, Frame::negBelow)) / safeScale(extract(frames, Frame::negBelow)));
        double posWallTrend = clamp01(linearSlope(extract(frames, Frame::maxPosGamma)) / safeScale(extract(frames, Frame::maxPosGamma)));

        // Convexity confirmation: both worsenings present -> amplify
        double convexityConfirm = clamp01(Math.min(negBelowTrend, posWallTrend));

        // Core drift score: mostly worsening + small boost from convexity confirmation.
        double driftScore = clamp01(0.85 * worsening + CONVEXITY_CONFIRM_WEIGHT * convexityConfirm);

        List<String> reasons = new ArrayList<>();
        if (driftScore >= DRIFT_WARN) {
            reasons.add("GEX_STRUCTURAL_DRIFT");
        }
        if (worsening >= 0.60) {
            reasons.add("EDGE_PROXY_WORSENING");
        }
        if (negBelowTrend >= 0.60) {
            reasons.add("NEG_GAMMA_BELOW_GROWING");
        }
        if (posWallTrend >= 0.60) {
            reasons.add("POS_WALL_STRENGTHENING");
        }
        if (wallMigrated) {
            reasons.add("POS_WALL_MIGRATED");
        }

        DriftDirection direction = driftScore < DRIFT_WARN
                ? DriftDirection.NEUTRAL
                : (slopeNorm < 0 ? DriftDirection.AGAINST_POSITION : DriftDirection.FAVORABLE);

        EdgeLossSeverity suggested = severityFromDrift(driftScore, wallMigrated);

        return new StructuralDrift(
                driftScore,
                slopeNorm,
                wallMigrated,
                direction,
                suggested,
                reasons
        );
    }

    /* ============================================================
     * Internals
     * ============================================================ */

    private static Frame toFrame(Snapshot s) {
        double spot = s.spot();
        double lo = spot * (1.0 - STRIKE_BAND_PCT);
        double hi = spot * (1.0 + STRIKE_BAND_PCT);

        double posAbove = 0.0;
        double posBelow = 0.0;
        double negAbove = 0.0;
        double negBelow = 0.0;

        double maxPosGamma = Double.NEGATIVE_INFINITY;
        double maxPosStrike = Double.NaN;

        double maxNegAbs = Double.NEGATIVE_INFINITY;
        double maxNegStrike = Double.NaN;

        for (int i = 0; i < s.strikes().size(); i++) {
            double k = s.strikes().get(i);
            double g = s.netGamma().get(i);

            if (k < lo || k > hi) {
                continue;
            }

            boolean above = (k >= spot);
            if (g >= 0.0) {
                if (above) {
                    posAbove += g;
                } else {
                    posBelow += g;
                }
                if (g > maxPosGamma) {
                    maxPosGamma = g;
                    maxPosStrike = k;
                }
            } else {
                double a = Math.abs(g);
                if (above) {
                    negAbove += a;
                } else {
                    negBelow += a;
                }
                if (a > maxNegAbs) {
                    maxNegAbs = a;
                    maxNegStrike = k;
                }
            }
        }

        if (maxPosGamma == Double.NEGATIVE_INFINITY) {
            maxPosGamma = 0.0;
        }
        if (maxNegAbs == Double.NEGATIVE_INFINITY) {
            maxNegAbs = 0.0;
        }

        // Simple asymmetry proxy: (posAbove - negBelow).
        double asymmetry = posAbove - negBelow;

        // Net balance proxy
        double netBalance = (posAbove + posBelow) - (negAbove + negBelow);

        return new Frame(
                s.capturedAt(),
                spot,
                posAbove,
                posBelow,
                negAbove,
                negBelow,
                maxPosGamma,
                maxNegAbs,
                maxPosStrike,
                maxNegStrike,
                asymmetry,
                netBalance
        );
    }

    private static boolean dominantWallMigrated(List<Frame> frames) {
        // Wall strike may be NaN if none present; ignore those frames.
        List<Double> wallStrikes = new ArrayList<>();
        for (Frame f : frames) {
            if (!Double.isNaN(f.maxPosStrike())) {
                wallStrikes.add(f.maxPosStrike());
            }
        }
        if (wallStrikes.size() < MIN_SNAPSHOTS) {
            return false;
        }

        // Count distinct steps: migration means the dominant strike changes meaningfully.
        // Use first and last and compare by "steps" using unique sorted strikes.
        double first = wallStrikes.get(0);
        double last = wallStrikes.get(wallStrikes.size() - 1);

        // Approximate steps by comparing against unique strikes present in the window.
        List<Double> uniq = new ArrayList<>();
        for (double k : wallStrikes) {
            if (!containsClose(uniq, k, 1e-9)) {
                uniq.add(k);
            }
        }
        uniq.sort(Double::compareTo);

        int iFirst = nearestIndex(uniq, first);
        int iLast = nearestIndex(uniq, last);

        return Math.abs(iLast - iFirst) >= WALL_MIGRATION_STEPS;
    }

    private static EdgeLossSeverity severityFromDrift(double driftScore, boolean wallMigrated) {
        if (driftScore >= DRIFT_CRITICAL && wallMigrated) {
            return EdgeLossSeverity.CRITICAL;
        }
        if (driftScore >= DRIFT_ACTION) {
            return EdgeLossSeverity.ACTIONABLE;
        }
        if (driftScore >= DRIFT_WARN) {
            return EdgeLossSeverity.WARNING;
        }
        return EdgeLossSeverity.WARNING;
    }

    /* ============================================================
     * Math helpers
     * ============================================================ */

    private static double linearSlope(List<Double> y) {
        // Regression slope on x = 0..n-1
        int n = y.size();
        if (n < 2) {
            return 0.0;
        }

        double sumX = 0.0;
        double sumY = 0.0;
        double sumXX = 0.0;
        double sumXY = 0.0;

        for (int i = 0; i < n; i++) {
            double x = i;
            double v = y.get(i);
            sumX += x;
            sumY += v;
            sumXX += x * x;
            sumXY += x * v;
        }

        double denom = (n * sumXX - sumX * sumX);
        if (Math.abs(denom) < 1e-9) {
            return 0.0;
        }
        return (n * sumXY - sumX * sumY) / denom;
    }

    private static double robustScale(List<Double> y) {
        // Use median(|y|) as scale proxy.
        List<Double> abs = new ArrayList<>(y.size());
        for (double v : y) {
            abs.add(Math.abs(v));
        }
        abs.sort(Double::compareTo);
        return median(abs);
    }

    private static double safeScale(List<Double> y) {
        double s = robustScale(y);
        return s <= 1e-9 ? 1.0 : s;
    }

    private static double median(List<Double> sorted) {
        int n = sorted.size();
        if (n == 0) {
            return 0.0;
        }
        if ((n & 1) == 1) {
            return sorted.get(n / 2);
        }
        return 0.5 * (sorted.get(n / 2 - 1) + sorted.get(n / 2));
    }

    private static double clamp01(double v) {
        if (v < 0.0) {
            return 0.0;
        }
        if (v > 1.0) {
            return 1.0;
        }
        return v;
    }

    private static <T> List<Double> extract(List<Frame> frames, DoubleExtractor extractor) {
        List<Double> out = new ArrayList<>(frames.size());
        for (Frame f : frames) {
            out.add(extractor.get(f));
        }
        return out;
    }

    @FunctionalInterface
    private interface DoubleExtractor {
        double get(Frame f);
    }

    private static boolean containsClose(List<Double> xs, double v, double eps) {
        for (double x : xs) {
            if (Math.abs(x - v) <= eps) {
                return true;
            }
        }
        return false;
    }

    private static int nearestIndex(List<Double> sorted, double v) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int best = 0;
        double bestD = Math.abs(sorted.get(0) - v);
        for (int i = 1; i < sorted.size(); i++) {
            double d = Math.abs(sorted.get(i) - v);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /* ============================================================
     * Optional utility: for logging / telemetry
     * ============================================================ */

    public static String fmt(StructuralDrift d) {
        if (d == null) {
            return "null";
        }
        return "driftScore=" + round3(d.driftScore())
                + " slope=" + round3(d.driftSlope())
                + " wallMigrated=" + d.wallMigrated()
                + " direction=" + d.direction()
                + " suggested=" + d.suggestedSeverity()
                + " reasons=" + d.reasons();
    }

    private static String round3(double v) {
        return String.format("%.3f", v);
    }
}