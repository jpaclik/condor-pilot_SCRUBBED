package com.jep.condors.gex.search.stage.support;

import java.util.List;

public record KnobDto(
        String key,
        String description,
        List<?> possibleValues,
        Object defaultValue,
        String currentValue
) {}