package com.jep.condors.gex.open;

import java.util.ArrayList;
import java.util.List;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class GexCluster {

    private final List<GexRow> rows = new ArrayList<>();
    private double strikeIncrement = 5.0; // optional override
    
    private double wallConfidence = 0.0; // 0..1, default no confidence

    public double getWallConfidence() {
        return wallConfidence;
    }

    public void setWallConfidence(double wallConfidence) {
        this.wallConfidence = wallConfidence;
    }

    public GexCluster(GexRow first) {
        rows.add(first);
    }

    public void add(GexRow row) {
        rows.add(row);
    }

    public List<GexRow> getRows() {
        return rows;
    }
    
    public static GexCluster pickDominantCluster(List<GexCluster> clusters) {
        if (clusters == null || clusters.isEmpty()) {
            return null;
        }

        return clusters.stream()
                .max((a, b) -> Double.compare(a.getTotalAbsGex(), b.getTotalAbsGex()))
                .orElse(null);
    }

    public double getLowStrike() {
        return rows.stream()
                .map(GexRow::getStrike)
                .min(Double::compare)
                .orElse(Double.NaN);
    }

    public double getHighStrike() {
        return rows.stream()
                .map(GexRow::getStrike)
                .max(Double::compare)
                .orElse(Double.NaN);
    }

    public double getPeakStrike() {
        return rows.stream()
                .max((a,b) -> Double.compare(Math.abs(a.getSignedGex()), Math.abs(b.getSignedGex())))
                .map(GexRow::getStrike)
                .orElse(Double.NaN);
    }

    public double getTotalAbsGex() {
        return rows.stream()
                .mapToDouble(r -> Math.abs(r.getSignedGex()))
                .sum();
    }

    public double getStrikeIncrement() {
        return strikeIncrement;
    }

    public void setStrikeIncrement(double increment) {
        this.strikeIncrement = increment;
    }
    
    /**
     * Prints an OA-style bar chart for this cluster.
     *
     * Example:
     *   290 |██████████████████  33.0M
     */
    public void printVisualBars() {
        double maxGex = getRows().stream()
                .mapToDouble(r -> Math.abs(r.getSignedGex()))
                .max()
                .orElse(1.0);

        log.debug("Wall Cluster (" +
                String.format("%.0f–%.0f", getLowStrike(), getHighStrike()) + "):");

        for (GexRow r : getRows()) {
            double gex = Math.abs(r.getSignedGex());
            int barLen = (int) Math.round((gex / maxGex) * 28.0); // 28 char bar width
            String bar = "█".repeat(Math.max(1, barLen));

            log.debug(
                    String.format("  %-5.0f |%-28s  %,.1fM",
                            r.getStrike(),
                            bar,
                            gex / 1_000_000.0
                    )
            );
        }
    }
    
}
