package com.jep.condors.gex.visual;

import java.awt.BasicStroke;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.knowm.xchart.BitmapEncoder;
import org.knowm.xchart.XYChart;
import org.knowm.xchart.XYChartBuilder;
import org.knowm.xchart.XYSeries;
import org.knowm.xchart.style.markers.None;
import org.springframework.stereotype.Service;

@Service
public class GexChartRenderService {

    private static final Color POSITIVE_GAMMA_COLOR = new Color(60, 180, 75);
    private static final Color NEGATIVE_GAMMA_COLOR = new Color(200, 60, 60);
    private static final Color SPOT_COLOR = Color.BLUE;
    private static final Color SHORT_STRIKE_COLOR = new Color(255, 140, 0);
    private static final Color LONG_STRIKE_COLOR = Color.GRAY;
    private static final Color DOMINANT_WALL_COLOR = new Color(180, 0, 180);

    public byte[] renderChart(GexChartSnapshot snapshot) {

        XYChart chart = new XYChartBuilder()
                .width(1000)
                .height(600)
                .title(snapshot.getSymbol() + " GEX Landscape")
                .xAxisTitle("Strike")
                .yAxisTitle("Net Gamma")
                .build();

        chart.getStyler().setLegendVisible(false);
        chart.getStyler().setChartBackgroundColor(Color.WHITE);
        chart.getStyler().setPlotGridLinesVisible(true);

        List<Double> strikes = snapshot.getStrikes();
        List<Double> gamma = snapshot.getNetGamma();

        if (strikes == null || gamma == null || strikes.isEmpty()) {
            throw new IllegalArgumentException("GEX snapshot contains no data.");
        }

        double minY = Collections.min(gamma);
        double maxY = Collections.max(gamma);

        double padding = (maxY - minY) * 0.15;
        if (padding == 0) {
            padding = 1.0;
        }

        minY -= padding;
        maxY += padding;

        // --------------------------------------------------
        // Render gamma bars
        // --------------------------------------------------
        for (int i = 0; i < strikes.size(); i++) {

            double x = strikes.get(i);
            double y = gamma.get(i);

            XYSeries bar = chart.addSeries(
                    "bar-" + i,
                    new double[]{x, x},
                    new double[]{0.0, y}
            );

            bar.setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Line);
            bar.setLineColor(y >= 0 ? POSITIVE_GAMMA_COLOR : NEGATIVE_GAMMA_COLOR);
            bar.setLineStyle(new BasicStroke(10f));
            bar.setMarker(new None());
        }

        // --------------------------------------------------
        // Cumulative gamma overlay (normalized)
        // --------------------------------------------------
        List<Double> cumulative = new ArrayList<>();
        double running = 0.0;

        for (double g : gamma) {
            running += g;
            cumulative.add(running);
        }

        double maxAbsGammaBars = gamma.stream()
                .mapToDouble(Math::abs)
                .max()
                .orElse(1.0);

        double maxAbsCum = cumulative.stream()
                .mapToDouble(Math::abs)
                .max()
                .orElse(1.0);

        double scale = maxAbsGammaBars / maxAbsCum;

        List<Double> normalizedCum = cumulative.stream()
                .map(v -> v * scale)
                .toList();

        XYSeries cumulativeSeries = chart.addSeries(
                "cumulative",
                strikes,
                normalizedCum
        );

        cumulativeSeries.setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Line);
        cumulativeSeries.setLineColor(new Color(0, 90, 160));
        cumulativeSeries.setLineStyle(new BasicStroke(2f));
        cumulativeSeries.setMarker(new None());
        
        addZeroLine(chart, strikes);

        // --------------------------------------------------
        // Dominant wall detection
        // --------------------------------------------------
        double dominantStrike = strikes.get(0);
        double maxAbsGammaForWall = Math.abs(gamma.get(0));

        for (int i = 1; i < gamma.size(); i++) {
            double abs = Math.abs(gamma.get(i));
            if (abs > maxAbsGammaForWall) {
                maxAbsGammaForWall = abs;
                dominantStrike = strikes.get(i);
            }
        }

        addVerticalLine(chart, dominantStrike, minY, maxY, DOMINANT_WALL_COLOR, 4f);

        // Spot
        addVerticalLine(chart, snapshot.getSpot(), minY, maxY, SPOT_COLOR, 3f);

        if (snapshot.getShortPut() != null) {
            addVerticalLine(chart, snapshot.getShortPut(), minY, maxY, SHORT_STRIKE_COLOR, 3f);
        }

        if (snapshot.getShortCall() != null) {
            addVerticalLine(chart, snapshot.getShortCall(), minY, maxY, SHORT_STRIKE_COLOR, 3f);
        }

        if (snapshot.getLongPut() != null) {
            addVerticalLine(chart, snapshot.getLongPut(), minY, maxY, LONG_STRIKE_COLOR, 1.5f);
        }

        if (snapshot.getLongCall() != null) {
            addVerticalLine(chart, snapshot.getLongCall(), minY, maxY, LONG_STRIKE_COLOR, 1.5f);
        }

        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            BitmapEncoder.saveBitmap(chart, out, BitmapEncoder.BitmapFormat.PNG);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Failed to render GEX chart", e);
        }
    }

    private void addZeroLine(XYChart chart, List<Double> strikes) {

        if (strikes == null || strikes.isEmpty()) {
            return;
        }

        double minX = strikes.get(0);
        double maxX = strikes.get(strikes.size() - 1);

        XYSeries zero = chart.addSeries(
                "zero-line-" + System.nanoTime(),
                new double[]{minX, maxX},
                new double[]{0.0, 0.0}
        );

        zero.setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Line);
        zero.setLineColor(new Color(180, 180, 180));
        zero.setLineStyle(new BasicStroke(1f));
        zero.setMarker(new None());
    }

    private void addVerticalLine(XYChart chart,
                                 double x,
                                 double minY,
                                 double maxY,
                                 Color color,
                                 float strokeWidth) {

        XYSeries line = chart.addSeries(
                "vline-" + x + "-" + System.nanoTime(),
                new double[]{x, x},
                new double[]{minY, maxY}
        );

        line.setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Line);
        line.setLineColor(color);
        line.setLineStyle(new BasicStroke(strokeWidth));
        line.setMarker(new None());
    }
}
