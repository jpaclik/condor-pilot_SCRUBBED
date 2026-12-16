package com.jep.condors.gex.search.stage.support;

import java.util.List;

import org.springframework.stereotype.Component;

@Component
public class GexKnobs implements KnobProvider {

	private static final String STAGE = "load-market-data";

    // ------------------------------------------------------------
    // Strike window
    // ------------------------------------------------------------

    public static final TuningKnobDefinition<Double> GEX_STRIKE_WINDOW_PRIMARY_LOW =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "strikeWindow.primary.low",
                    "Lower bound of strike window used when inferring strike spacing (pct of spot)",
                    List.of(0.85, 0.88, 0.90, 0.92, 0.95),
                    0.90,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> GEX_STRIKE_WINDOW_PRIMARY_HIGH =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "strikeWindow.primary.high",
                    "Upper bound of strike window used when inferring strike spacing (pct of spot)",
                    List.of(1.05, 1.08, 1.10, 1.12, 1.15),
                    1.10,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    // ------------------------------------------------------------
    // Minimum strikes required before widening window
    // ------------------------------------------------------------

    public static final TuningKnobDefinition<Integer> GEX_STRIKE_MIN_PRIMARY =
            TuningKnobDefinition.intKnob(
                    STAGE,
                    "strikeWindow.minCountPrimary",
                    "Minimum strikes required in primary window before expanding",
                    List.of(15, 20, 25, 30, 40),
                    30,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Integer> GEX_STRIKE_MIN_FALLBACK =
            TuningKnobDefinition.intKnob(
                    STAGE,
                    "strikeWindow.minCountFallback",
                    "Minimum strikes required in fallback window before using default spacing",
                    List.of(10, 15, 20, 25, 30),
                    20,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    // ------------------------------------------------------------
    // Strike diff filtering
    // ------------------------------------------------------------

    public static final TuningKnobDefinition<Double> GEX_STRIKE_DIFF_MAX_PRIMARY =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "strikeDiff.maxPrimary",
                    "Maximum strike gap considered when inferring spacing",
                    List.of(1.5, 2.0, 2.5, 3.0, 4.0),
                    2.5,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> GEX_STRIKE_DIFF_PERCENTILE =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "strikeDiff.percentile",
                    "Percentile used when estimating strike spacing",
                    List.of(0.05, 0.10, 0.20, 0.30, 0.50),
                    0.10,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );

    // ------------------------------------------------------------
    // Wall filtering
    // ------------------------------------------------------------

    public static final TuningKnobDefinition<Double> GEX_MIN_WALL_DISTANCE =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "wall.minDistancePct",
                    "Minimum distance from spot for a wall to qualify",
                    List.of(0.005, 0.01, 0.015, 0.02, 0.03),
                    0.01,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    public static final TuningKnobDefinition<Double> GEX_MIN_WALL_CONFIDENCE =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "wall.minConfidence",
                    "Minimum wall confidence required",
                    List.of(0.10, 0.15, 0.20),
                    0.15,
                    KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
            );

    // ------------------------------------------------------------
    // Cluster radius
    // ------------------------------------------------------------

    public static final TuningKnobDefinition<Double> GEX_CLUSTER_RADIUS =
            TuningKnobDefinition.doubleKnob(
                    STAGE,
                    "cluster.radius",
                    "Cluster merge radius (in strike increments)",
                    List.of(0.0, 0.5, 1.0, 1.5),
                    0.0,
                    KnobProfileDirection.LOWER_IS_MORE_CONSERVATIVE
            );
}