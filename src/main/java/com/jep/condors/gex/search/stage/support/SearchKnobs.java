package com.jep.condors.gex.search.stage.support;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Getter;

@Getter
public class SearchKnobs {

    private final Map<String,String> raw;
    private final Map<String,String> resolved = new LinkedHashMap<>();

    public SearchKnobs(Map<String,String> raw) {
        this.raw = new HashMap<>(raw); // ensure mutability
    }

    public <T> T get(TuningKnobDefinition<T> knob) {

        String value = raw.get(knob.fullKey());

        T result;
        if (value == null || value.isBlank()) {
            result = knob.getDefaultValue();
        } else {
            result = knob.parse(value);
        }

        resolved.put(knob.fullKey(), result == null ? "null" : result.toString());
        return result;
    }

    public Map<String,String> getResolvedSnapshot() {
        return Collections.unmodifiableMap(resolved);
    }

    public void override(Map<String,String> overrides){
        if (overrides == null) {
            return;
        }
        this.raw.putAll(overrides);
    }
}