package com.jep.condors.gex.search.stage.support;

import java.util.List;
import java.util.function.Function;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class TuningKnobDefinition<T> {

    private final String stageKey;
    private final String name;
    private final String help;
    private final String format;
    private final List<T> possibleValues;
    private final T defaultValue;
    private final KnobProfileDirection profileDirection;
    private final Function<String, T> parser;

    public String fullKey() {
        return stageKey + "." + name;
    }

    public T parse(String rawValue) {
        return parser.apply(rawValue);
    }

    public boolean isAllowed(T value) {
        return possibleValues == null
                || possibleValues.isEmpty()
                || possibleValues.contains(value);
    }

    // ------------------------------------------------------------
    // Factory helpers
    // ------------------------------------------------------------

    public static TuningKnobDefinition<Double> doubleKnob(
            String stageKey,
            String name,
            String help,
            List<Double> possibleValues,
            Double defaultValue,
            KnobProfileDirection direction) {

        return new TuningKnobDefinition<>(
                stageKey,
                name,
                help,
                "double",
                possibleValues,
                defaultValue,
                direction,
                Double::parseDouble
        );
    }
    
    public static TuningKnobDefinition<Integer> intKnob(
            String stageKey,
            String name,
            String help,
            List<Integer> possibleValues,
            Integer defaultValue,
            KnobProfileDirection direction) {

        return new TuningKnobDefinition<>(
                stageKey,
                name,
                help,
                "integer",
                possibleValues,
                defaultValue,
                direction,
                Integer::parseInt
        );
    }
}