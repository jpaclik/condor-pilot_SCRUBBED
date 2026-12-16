package com.jep.condors.gex.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.jep.condors.gex.open.GexCluster;
import com.jep.condors.gex.open.GexRow;

public final class GexOaProfilePrinter {

    private static final int HALF_WIDTH = 22;   // bars left + bars right
    private static final int MAX_LINES = 120;   // prevent insane logs
    private static final double DEFAULT_BAND_PCT = 0.30; // show +/-30% around spot

    private GexOaProfilePrinter() {
    }

    /**
     * Prints an OA-style profile view:
     * - Strike-level net GEX (calls positive, puts negative)
     * - Spot marker
     * - Cluster membership (P0/P1..., C0/C1...)
     * - Cluster peaks and confidence
     */
    public static void print(
            String symbol,
            double spot,
            List<GexRow> putRows,
            List<GexRow> callRows,
            GexAnalysis analysis
    ) {
        if (symbol == null) {
            symbol = "?";
        }
        if (putRows == null) {
            putRows = List.of();
        }
        if (callRows == null) {
            callRows = List.of();
        }
        if (analysis == null) {
            throw new IllegalArgumentException("analysis must not be null");
        }

        Map<Double, Double> netByStrike = buildNetByStrike(putRows, callRows);
        List<Double> strikes = new ArrayList<>(netByStrike.keySet());
        strikes.sort(Comparator.naturalOrder());

        if (strikes.isEmpty()) {
            System.out.println("[GEX] " + symbol + " no strikes to print.");
            return;
        }

        double low = spot * (1.0 - DEFAULT_BAND_PCT);
        double high = spot * (1.0 + DEFAULT_BAND_PCT);

        List<Double> filteredStrikes = new ArrayList<>();
        for (Double k : strikes) {
            if (k == null) {
                continue;
            }
            if (k >= low && k <= high) {
                filteredStrikes.add(k);
            }
        }
        if (filteredStrikes.isEmpty()) {
            filteredStrikes = strikes;
        }

        if (filteredStrikes.size() > MAX_LINES) {
            // downsample evenly
            List<Double> sampled = new ArrayList<>();
            int step = (int) Math.ceil((double) filteredStrikes.size() / (double) MAX_LINES);
            if (step < 1) {
                step = 1;
            }
            for (int i = 0; i < filteredStrikes.size(); i += step) {
                sampled.add(filteredStrikes.get(i));
            }
            filteredStrikes = sampled;
        }

        double maxAbs = 0.0;
        for (Double k : filteredStrikes) {
            Double v = netByStrike.get(k);
            if (v == null) {
                continue;
            }
            double abs = Math.abs(v.doubleValue());
            if (abs > maxAbs) {
                maxAbs = abs;
            }
        }
        if (maxAbs <= 0.0) {
            maxAbs = 1.0;
        }

        Map<Double, String> strikeTags = buildStrikeTags(
                analysis.putClusters(),
                analysis.callClusters()
        );

        Set<Double> putPeaks = extractPeaks(analysis.putClusters());
        Set<Double> callPeaks = extractPeaks(analysis.callClusters());

        System.out.println("");
        System.out.println("======================================================================");
        System.out.println(String.format(Locale.ROOT,
                "[GEX OA] %s  spot=%.2f  totalGex=%.3f  putConf=%.2f  callConf=%.2f",
                symbol,
                spot,
                analysis.totalGex(),
                analysis.putWallConfidence(),
                analysis.callWallConfidence()
        ));
        System.out.println("Legend: left bars = PUT(-), right bars = CALL(+). Tags: P0.., C0..  Peaks: ^P/^C");
        System.out.println("----------------------------------------------------------------------");

        for (Double strike : filteredStrikes) {
            double net = netByStrike.get(strike);

            boolean isSpotLine = isNearSpot(strike, spot);
            String spotMark = isSpotLine ? " <SPOT>" : "";

            String tag = strikeTags.getOrDefault(strike, "");
            if (!tag.isEmpty()) {
                tag = " " + tag;
            }

            String peakMark = "";
            if (putPeaks.contains(strike)) {
                peakMark += " ^P";
            }
            if (callPeaks.contains(strike)) {
                peakMark += " ^C";
            }

            String bars = renderBars(net, maxAbs);

            System.out.println(String.format(Locale.ROOT,
                    "%8.2f  %s  net=%s%s%s%s",
                    strike,
                    bars,
                    formatMillions(net),
                    spotMark,
                    tag,
                    peakMark
            ));
        }

        System.out.println("----------------------------------------------------------------------");
        System.out.println("[PUT CLUSTERS]");
        printClusterSummaries(analysis.putClusters());

        System.out.println("[CALL CLUSTERS]");
        printClusterSummaries(analysis.callClusters());

        System.out.println("======================================================================");
        System.out.println("");
    }

    private static Map<Double, Double> buildNetByStrike(List<GexRow> putRows, List<GexRow> callRows) {
        Map<Double, Double> net = new HashMap<>();

        // In your GexAnalysisService, signedGex is positive magnitude for both calls and puts.
        // We convert it to "OA-style net" by applying sign:
        // calls = +abs, puts = -abs.
        for (GexRow r : callRows) {
            if (r == null) {
                continue;
            }
            double strike = r.getStrike();
            double v = Math.abs(r.getSignedGex());
            net.merge(strike, v, Double::sum);
        }

        for (GexRow r : putRows) {
            if (r == null) {
                continue;
            }
            double strike = r.getStrike();
            double v = -Math.abs(r.getSignedGex());
            net.merge(strike, v, Double::sum);
        }

        return net;
    }

    private static Map<Double, String> buildStrikeTags(List<GexCluster> putClusters, List<GexCluster> callClusters) {
        Map<Double, String> tags = new HashMap<>();

        if (putClusters != null) {
            for (int i = 0; i < putClusters.size(); i++) {
                GexCluster c = putClusters.get(i);
                if (c == null || c.getRows() == null) {
                    continue;
                }
                for (GexRow r : c.getRows()) {
                    if (r == null) {
                        continue;
                    }
                    tags.merge(r.getStrike(), "P" + i, (a, b) -> a + "," + b);
                }
            }
        }

        if (callClusters != null) {
            for (int i = 0; i < callClusters.size(); i++) {
                GexCluster c = callClusters.get(i);
                if (c == null || c.getRows() == null) {
                    continue;
                }
                for (GexRow r : c.getRows()) {
                    if (r == null) {
                        continue;
                    }
                    tags.merge(r.getStrike(), "C" + i, (a, b) -> a + "," + b);
                }
            }
        }

        return tags;
    }

    private static Set<Double> extractPeaks(List<GexCluster> clusters) {
        Set<Double> peaks = new HashSet<>();
        if (clusters == null) {
            return peaks;
        }
        for (GexCluster c : clusters) {
            if (c == null) {
                continue;
            }
            double peak = c.getPeakStrike();
            if (Double.isFinite(peak)) {
                peaks.add(peak);
            }
        }
        return peaks;
    }

    private static String renderBars(double net, double maxAbs) {
        int leftLen = 0;
        int rightLen = 0;

        double abs = Math.abs(net);
        double scaled = abs / maxAbs;
        if (scaled < 0.0) {
            scaled = 0.0;
        }
        if (scaled > 1.0) {
            scaled = 1.0;
        }

        int len = (int) Math.round(scaled * HALF_WIDTH);
        if (len < 0) {
            len = 0;
        }
        if (len > HALF_WIDTH) {
            len = HALF_WIDTH;
        }

        if (net < 0.0) {
            leftLen = len;
        } else if (net > 0.0) {
            rightLen = len;
        }

        String left = repeat('█', leftLen);
        String right = repeat('█', rightLen);

        left = padLeft(left, HALF_WIDTH);
        right = padRight(right, HALF_WIDTH);

        return left + "│" + right;
    }

    private static String padLeft(String s, int width) {
        int missing = width - s.length();
        if (missing <= 0) {
            return s;
        }
        return repeat(' ', missing) + s;
    }

    private static String padRight(String s, int width) {
        int missing = width - s.length();
        if (missing <= 0) {
            return s;
        }
        return s + repeat(' ', missing);
    }

    private static String repeat(char ch, int count) {
        if (count <= 0) {
            return "";
        }
        return String.valueOf(ch).repeat(count);
    }

    private static boolean isNearSpot(double strike, double spot) {
        if (!Double.isFinite(strike) || !Double.isFinite(spot) || spot <= 0.0) {
            return false;
        }
        // consider the "nearest strike" as spot line if within 0.2% (tweak as needed)
        double pct = Math.abs((strike - spot) / spot);
        return pct <= 0.002;
    }

    private static String formatMillions(double v) {
        double m = v / 1_000_000.0;
        return String.format(Locale.ROOT, "%+.2fM", m);
    }

    private static void printClusterSummaries(List<GexCluster> clusters) {
        if (clusters == null || clusters.isEmpty()) {
            System.out.println("  (none)");
            return;
        }

        for (int i = 0; i < clusters.size(); i++) {
            GexCluster c = clusters.get(i);
            if (c == null) {
                continue;
            }
            System.out.println(String.format(Locale.ROOT,
                    "  [%d] %.0f–%.0f  peak=%.0f  rows=%d  totalAbs=%s  conf=%.2f",
                    i,
                    c.getLowStrike(),
                    c.getHighStrike(),
                    c.getPeakStrike(),
                    (c.getRows() != null ? c.getRows().size() : 0),
                    formatMillions(c.getTotalAbsGex()),
                    c.getWallConfidence()
            ));
        }
    }
}

